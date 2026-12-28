package com.example.kernel

/**
 * 特征树 DAG 增量重算引擎：
 * - 拓扑排序计算依赖顺序
 * - 语义拓扑命名检查（FaceRef 丢失时置为 BROKEN_REF，不静默改错面）
 * - 失败时保留 lastValidMesh 并记录告警原因
 * - 支持 Rollback Bar 回退游标截取活跃特征集合
 * - 自动生成 BOM 材料清单
 */
data class FeatureEvalState(
    val featureId: String,
    val status: FeatureStatus,
    val message: String? = null,
    val mesh: CadMesh? = null,
    val lastValidMesh: CadMesh? = null,
)

data class RebuildOutput(
    val solvedSketches: Map<String, SketchDoc>,
    val sketchCaches: Map<String, SketchSolveCache>,
    val featureStates: Map<String, FeatureEvalState>,
    val renderMeshes: List<CadMesh>,
    val bomEntries: List<BomEntry>,
    val totalTriangles: Int,
)

object FeatureTreeEngine {
    const val LOD_WARN_TRIANGLES = 12000

    fun rebuild(
        project: ProjectDocument,
        previousValidMeshes: Map<String, CadMesh> = emptyMap(),
    ): RebuildOutput {
        // 1. 求解全部草图
        val solvedSketches = mutableMapOf<String, SketchDoc>()
        val sketchCaches = mutableMapOf<String, SketchSolveCache>()
        for (sk in project.sketches) {
            val res = ConstraintSolver.solve(sk)
            solvedSketches[sk.id] = res.sketch
            sketchCaches[sk.id] = res.cache
        }

        // 2. 应用 Rollback Bar 截取活跃节点
        val cutoff = project.effectiveRollbackIndex()
        val activeNodes = if (project.features.isEmpty() || cutoff < 0) emptyList()
        else project.features.take(cutoff + 1)

        // 3. 拓扑排序 DAG
        val orderedNodes = topologicalSort(activeNodes)
        val featureStates = mutableMapOf<String, FeatureEvalState>()
        val currentMeshes = mutableMapOf<String, CadMesh>()
        val consumedTargetIds = mutableSetOf<String>()

        for (node in orderedNodes) {
            val fallback = previousValidMeshes[node.id]
            if (!node.enabled || node.suppressed) {
                featureStates[node.id] = FeatureEvalState(
                    featureId = node.id,
                    status = FeatureStatus.VALID,
                    message = if (node.suppressed) "已抑制" else "已禁用",
                    mesh = null,
                    lastValidMesh = fallback,
                )
                continue
            }

            val mat = DefaultMaterials.firstOrNull { it.id == node.materialId } ?: DefaultMaterials.first()

            when (val p = node.params) {
                is FeatureParams.SketchParams -> {
                    val cache = sketchCaches[p.sketchId]
                    val status = when {
                        cache == null -> FeatureStatus.BROKEN_REF
                        cache.status == SolverStatus.CONFLICTED -> FeatureStatus.FAILED
                        else -> FeatureStatus.VALID
                    }
                    val msg = when {
                        cache == null -> "引用草图不存在"
                        cache.status == SolverStatus.CONFLICTED -> "存在 ${cache.conflictedConstraintIds.size} 处约束冲突"
                        cache.closedLoops.isNotEmpty() -> "检测到 ${cache.closedLoops.size} 个闭合环"
                        cache.openGaps.isNotEmpty() -> "发现 ${cache.openGaps.size} 处断口"
                        else -> "草图开放"
                    }
                    featureStates[node.id] = FeatureEvalState(node.id, status, msg)
                }

                is FeatureParams.ExtrudeParams -> {
                    val sk = solvedSketches[p.sketchId]
                    val cache = sketchCaches[p.sketchId]
                    if (sk == null || cache == null) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.BROKEN_REF, "引用的草图已丢失", fallback, fallback)
                        fallback?.let { currentMeshes[node.id] = it }
                        continue
                    }
                    // 检查面引用拓扑命名是否仍然有效
                    val refFace = sk.attachment.faceRef
                    var plane = PlaneFrame.fromBase(sk.attachment.basePlane, sk.attachment.offsetMm)
                    if (refFace != null) {
                        val parentMesh = currentMeshes[refFace.featureId]
                        if (parentMesh == null || !parentMesh.faceTags.contains(refFace.semanticTag)) {
                            featureStates[node.id] = FeatureEvalState(
                                node.id,
                                FeatureStatus.BROKEN_REF,
                                "拓扑引用失效: ${refFace.semanticTag}",
                                fallback,
                                fallback,
                            )
                            fallback?.let { currentMeshes[node.id] = it }
                            continue
                        }
                        if (refFace.semanticTag.endsWith(":cap_top")) {
                            plane = PlaneFrame.fromBase(BasePlane.XY, parentMesh.bbox.max.z)
                        }
                    }

                    val outers = cache.closedLoops.filter { !it.isHole }
                    val holes = cache.closedLoops.filter { it.isHole }
                    val profile = outers.getOrNull(p.profileLoopIndex) ?: outers.firstOrNull()
                    if (profile == null) {
                        val gapHint = if (cache.openGaps.isNotEmpty()) {
                            "轮廓未闭合，最大断口 ${"%.1f".format(cache.openGaps.maxOf { it.distanceMm })} mm"
                        } else "未找到可拉伸的闭合轮廓"
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, gapHint, fallback, fallback)
                        fallback?.let { currentMeshes[node.id] = it }
                        continue
                    }

                    val res = MeshKernel.extrudeProfile(
                        featureId = node.id,
                        outer = profile,
                        holes = holes,
                        plane = plane,
                        depthMm = p.depthMm,
                        symmetric = p.symmetric,
                        reverse = p.reverse,
                        wallThicknessMm = p.wallThicknessMm,
                        materialColorHex = mat.colorHex,
                    )
                    res.fold(
                        onSuccess = { mesh ->
                            currentMeshes[node.id] = mesh
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.VALID, "面数 ${mesh.triangleCount}", mesh, mesh)
                        },
                        onFailure = { err ->
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, err.message, fallback, fallback)
                            fallback?.let { currentMeshes[node.id] = it }
                        }
                    )
                }

                is FeatureParams.RevolveParams -> {
                    val sk = solvedSketches[p.sketchId]
                    val cache = sketchCaches[p.sketchId]
                    val profile = cache?.closedLoops?.firstOrNull()
                    if (sk == null || profile == null) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, "旋转截面未闭合", fallback, fallback)
                        continue
                    }
                    val plane = PlaneFrame.fromBase(sk.attachment.basePlane, sk.attachment.offsetMm)
                    val res = MeshKernel.revolveProfile(node.id, profile, plane, p.angleDeg, p.axisOffsetXMm, p.segments, mat.colorHex)
                    res.fold(
                        onSuccess = { mesh ->
                            currentMeshes[node.id] = mesh
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.VALID, "旋转 ${p.angleDeg.toInt()}°", mesh, mesh)
                        },
                        onFailure = { err ->
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, err.message, fallback, fallback)
                        }
                    )
                }

                is FeatureParams.CutExtrudeParams -> {
                    val targetMesh = currentMeshes[p.targetFeatureId]
                    if (targetMesh == null) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.BROKEN_REF, "目标实体不可用或已被抑制", fallback, fallback)
                        continue
                    }
                    val faceRef = p.targetFaceRef
                    if (faceRef != null && !targetMesh.faceTags.contains(faceRef.semanticTag)) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.BROKEN_REF, "目标面引用失效: ${faceRef.semanticTag}")
                        continue
                    }
                    val res = MeshKernel.applyCutPreview(
                        cutFeatureId = node.id,
                        target = targetMesh,
                        shape = p.shape,
                        centerU = p.centerU,
                        centerV = p.centerV,
                        radiusOrWidthMm = p.radiusOrWidthMm,
                        heightMm = p.heightMm,
                        depthMm = p.depthMm,
                    )
                    res.fold(
                        onSuccess = { updated ->
                            currentMeshes[p.targetFeatureId] = updated
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.VALID, "${p.shape.labelZh}已应用", null, updated)
                        },
                        onFailure = { err ->
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, err.message)
                        }
                    )
                }

                is FeatureParams.BevelParams -> {
                    val targetMesh = currentMeshes[p.targetFeatureId]
                    if (targetMesh == null) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.BROKEN_REF, "目标实体不存在")
                        continue
                    }
                    val res = MeshKernel.applyBevel(node.id, targetMesh, p.radiusMm, p.isFillet)
                    res.fold(
                        onSuccess = { updated ->
                            currentMeshes[p.targetFeatureId] = updated
                            val label = if (p.isFillet) "圆角 R${p.radiusMm}" else "倒角 C${p.radiusMm}"
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.VALID, label)
                        },
                        onFailure = { err ->
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, err.message)
                        }
                    )
                }

                is FeatureParams.BooleanParams -> {
                    val base = currentMeshes[p.baseFeatureId]
                    val tool = currentMeshes[p.toolFeatureId]
                    if (base == null || tool == null) {
                        featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.BROKEN_REF, "布尔源实体缺失")
                        continue
                    }
                    val res = MeshKernel.applyBoolean(node.id, base, tool, p.operation)
                    res.fold(
                        onSuccess = { updated ->
                            currentMeshes[p.baseFeatureId] = updated
                            consumedTargetIds.add(p.toolFeatureId)
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.VALID, p.operation.labelZh)
                        },
                        onFailure = { err ->
                            featureStates[node.id] = FeatureEvalState(node.id, FeatureStatus.FAILED, err.message)
                        }
                    )
                }
            }
        }

        // 4. 筛选可见网格与生成 BOM 清单
        val renderMeshes = mutableListOf<CadMesh>()
        val bomEntries = mutableListOf<BomEntry>()
        for (node in activeNodes) {
            if (!node.enabled || node.suppressed || node.id in consumedTargetIds) continue
            val mesh = currentMeshes[node.id] ?: continue
            if (node.visible) renderMeshes.add(mesh)
            val mat = DefaultMaterials.firstOrNull { it.id == node.materialId } ?: DefaultMaterials.first()
            val volCm3 = mesh.volumeMm3 / 1000.0
            val weightKg = (mesh.volumeMm3 / 1e9) * mat.densityKgPerM3
            val b = mesh.bbox
            val unit = project.unitSystem
            bomEntries.add(
                BomEntry(
                    featureId = node.id,
                    partName = node.name,
                    materialName = mat.name,
                    bboxDesc = "${unit.format(b.sizeX, false)} × ${unit.format(b.sizeY, false)} × ${unit.format(b.sizeZ, false)} ${unit.symbol}",
                    volumeCm3 = volCm3,
                    weightKg = weightKg,
                    note = node.note.ifBlank { mat.specNote },
                )
            )
        }

        return RebuildOutput(
            solvedSketches = solvedSketches,
            sketchCaches = sketchCaches,
            featureStates = featureStates,
            renderMeshes = renderMeshes,
            bomEntries = bomEntries,
            totalTriangles = renderMeshes.sumOf { it.triangleCount },
        )
    }

    /**
     * DAG 拓扑排序（Kahn 算法，对环路做容错回退）
     */
    fun topologicalSort(nodes: List<FeatureNode>): List<FeatureNode> {
        val byId = nodes.associateBy { it.id }
        val inDegree = nodes.associate { it.id to it.dependencies.count { dep -> dep in byId } }.toMutableMap()
        val adj = mutableMapOf<String, MutableList<String>>()
        for (n in nodes) {
            for (dep in n.dependencies) {
                if (dep in byId) adj.getOrPut(dep) { mutableListOf() }.add(n.id)
            }
        }
        val queue = ArrayDeque<String>()
        nodes.filter { (inDegree[it.id] ?: 0) == 0 }.forEach { queue.add(it.id) }
        val result = mutableListOf<FeatureNode>()
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            byId[cur]?.let { result.add(it) }
            for (nxt in adj[cur].orEmpty()) {
                val d = (inDegree[nxt] ?: 0) - 1
                inDegree[nxt] = d
                if (d == 0) queue.add(nxt)
            }
        }
        // 兜底补齐（避免循环依赖丢失节点）
        if (result.size < nodes.size) {
            val seen = result.map { it.id }.toSet()
            nodes.filterNot { it.id in seen }.forEach { result.add(it) }
        }
        return result
    }
}
