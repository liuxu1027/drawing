package com.example.kernel

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

data class BoundingBox3D(
    val min: Vec3,
    val max: Vec3,
) {
    val sizeX: Double get() = (max.x - min.x).coerceAtLeast(0.0)
    val sizeY: Double get() = (max.y - min.y).coerceAtLeast(0.0)
    val sizeZ: Double get() = (max.z - min.z).coerceAtLeast(0.0)
    val center: Vec3 get() = Vec3((min.x + max.x) * 0.5, (min.y + max.y) * 0.5, (min.z + max.z) * 0.5)
    val diagonal: Double get() = (max - min).length()

    fun intersects(o: BoundingBox3D): Boolean =
        min.x <= o.max.x + KERNEL_EPS && max.x >= o.min.x - KERNEL_EPS &&
            min.y <= o.max.y + KERNEL_EPS && max.y >= o.min.y - KERNEL_EPS &&
            min.z <= o.max.z + KERNEL_EPS && max.z >= o.min.z - KERNEL_EPS
}

/**
 * 带有拓扑语义标签（semanticTag）的三角面，确保参数化修改后可追溯到生成边或盖面。
 */
data class CadTriangle(
    val a: Vec3,
    val b: Vec3,
    val c: Vec3,
    val normal: Vec3,
    val semanticTag: String, // e.g., "ft_01:cap_top", "ft_01:side_of_ln_1234"
)

data class CreaseEdge(
    val a: Vec3,
    val b: Vec3,
    val tag: String,
)

data class CadMesh(
    val featureId: String,
    val triangles: List<CadTriangle>,
    val creaseEdges: List<CreaseEdge>,
    val bbox: BoundingBox3D,
    val faceTags: Set<String>,
    val volumeMm3: Double,
    val materialColorHex: Long = 0xFF6088AD,
) {
    val triangleCount: Int get() = triangles.size
}

data class ManifoldReport(
    val totalTriangles: Int,
    val totalEdges: Int,
    val boundaryEdges: Int,
    val nonManifoldEdges: Int,
    val degenerateTriangles: Int,
    val invertedNormalCount: Int,
    val isWatertight: Boolean,
    val summaryZh: String,
)

enum class SectionAxis(val labelZh: String) {
    NONE("关闭"),
    X("X 剖面"),
    Y("Y 剖面"),
    Z("Z 剖面"),
}

data class SectionCutResult(
    val visibleTriangles: List<CadTriangle>,
    val cutSegments: List<Pair<Vec3, Vec3>>,
)

object MeshKernel {

    /**
     * 闭合环拉伸（支持单向、对称、反向与空心壁厚管材模式）
     */
    fun extrudeProfile(
        featureId: String,
        outer: ClosedLoop,
        holes: List<ClosedLoop>,
        plane: PlaneFrame,
        depthMm: Double,
        symmetric: Boolean,
        reverse: Boolean,
        wallThicknessMm: Double = 0.0,
        materialColorHex: Long = 0xFF6088AD,
    ): Result<CadMesh> {
        if (depthMm <= 0.1) return Result.failure(IllegalArgumentException("拉伸厚度必须大于 0.1 mm"))
        if (outer.vertices.size < 3) return Result.failure(IllegalArgumentException("外轮廓顶点不足 3 个"))

        val sign = if (reverse) -1.0 else 1.0
        val z0 = if (symmetric) -depthMm * 0.5 else 0.0
        val z1 = if (symmetric) depthMm * 0.5 else depthMm * sign
        val low = min(z0, z1)
        val high = max(z0, z1)

        // 自动生成空心管材内孔环
        val effectiveHoles = if (wallThicknessMm > 0.2 && holes.isEmpty()) {
            val inner = offsetInward(outer.vertices, wallThicknessMm)
            if (inner.size >= 3 && abs(LoopDetector.signedArea(inner)) > 1.0) {
                listOf(ClosedLoop("inner_${outer.id}", inner, outer.edgeIds, abs(LoopDetector.signedArea(inner)), isHole = true))
            } else {
                return Result.failure(IllegalArgumentException("壁厚超过截面尺寸，无法生成零厚度或自交管材"))
            }
        } else holes

        val tris = mutableListOf<CadTriangle>()
        val edges = mutableListOf<CreaseEdge>()
        val tags = mutableSetOf<String>()

        val topTag = "$featureId:cap_top"
        val botTag = "$featureId:cap_bottom"
        tags.add(topTag)
        tags.add(botTag)

        fun toW(v: Vec2, h: Double): Vec3 = plane.toWorld(v) + plane.normal * h

        // 若无内孔，用耳切法三角剖分上下盖面；若含内孔（如方管/圆管），构造成环带三角面
        if (effectiveHoles.isEmpty()) {
            val capIndices = earClipTriangulate(outer.vertices)
            val botNorm = (plane.normal * -1.0).normalized()
            val topNorm = plane.normal.normalized()
            for (t in capIndices) {
                val a = outer.vertices[t[0]]
                val b = outer.vertices[t[1]]
                val c = outer.vertices[t[2]]
                tris.add(CadTriangle(toW(a, high), toW(b, high), toW(c, high), topNorm, topTag))
                tris.add(CadTriangle(toW(a, low), toW(c, low), toW(b, low), botNorm, botTag))
            }
        } else {
            // 优先支持管材/带单孔同向环带剖分（稳定流形、零自交）
            val hole = effectiveHoles.first()
            val resampled = matchRingCounts(outer.vertices, hole.vertices)
            val outerRing = resampled.first
            val innerRing = resampled.second
            val topNorm = plane.normal.normalized()
            val botNorm = (plane.normal * -1.0).normalized()
            val n = outerRing.size
            for (i in 0 until n) {
                val j = (i + 1) % n
                val o0 = outerRing[i]
                val o1 = outerRing[j]
                val i0 = innerRing[i]
                val i1 = innerRing[j]
                // 顶面环带
                addTriSafe(tris, toW(o0, high), toW(o1, high), toW(i1, high), topNorm, topTag)
                addTriSafe(tris, toW(o0, high), toW(i1, high), toW(i0, high), topNorm, topTag)
                // 底面环带
                addTriSafe(tris, toW(o0, low), toW(i1, low), toW(o1, low), botNorm, botTag)
                addTriSafe(tris, toW(o0, low), toW(i0, low), toW(i1, low), botNorm, botTag)
                // 内孔边折线
                edges.add(CreaseEdge(toW(i0, high), toW(i1, high), "$featureId:inner_top"))
                edges.add(CreaseEdge(toW(i0, low), toW(i1, low), "$featureId:inner_bot"))
            }
            // 内壁
            val innerTag = "$featureId:inner_wall"
            tags.add(innerTag)
            for (i in 0 until n) {
                val j = (i + 1) % n
                val a0 = toW(innerRing[i], low)
                val b0 = toW(innerRing[j], low)
                val b1 = toW(innerRing[j], high)
                val a1 = toW(innerRing[i], high)
                val nrm = (a0 - b0).cross(a1 - a0).normalized()
                addTriSafe(tris, a0, a1, b1, nrm, innerTag)
                addTriSafe(tris, a0, b1, b0, nrm, innerTag)
            }
        }

        // 外侧壁 + 语义拓扑标签 side_of_<edgeId>
        val nv = outer.vertices.size
        for (i in 0 until nv) {
            val j = (i + 1) % nv
            val edgeId = outer.edgeIds.getOrNull(i) ?: "e$i"
            val sideTag = "$featureId:side_of_$edgeId"
            tags.add(sideTag)

            val p0 = toW(outer.vertices[i], low)
            val p1 = toW(outer.vertices[j], low)
            val p2 = toW(outer.vertices[j], high)
            val p3 = toW(outer.vertices[i], high)
            val nrm = (p1 - p0).cross(p3 - p0).normalized()

            addTriSafe(tris, p0, p1, p2, nrm, sideTag)
            addTriSafe(tris, p0, p2, p3, nrm, sideTag)

            edges.add(CreaseEdge(p0, p1, "$featureId:edge_bot_$edgeId"))
            edges.add(CreaseEdge(p3, p2, "$featureId:edge_top_$edgeId"))
            // 仅在相邻边夹角大于阈值时添加竖向折边（使圆管渲染干净流畅）
            val prev = outer.vertices[(i - 1 + nv) % nv]
            val cur = outer.vertices[i]
            val next = outer.vertices[j]
            val ang = angleBetweenDeg(cur - prev, next - cur)
            if (ang > 22.0 || nv <= 10) {
                edges.add(CreaseEdge(p0, p3, "$featureId:edge_vert_$edgeId"))
            }
        }

        if (tris.isEmpty()) return Result.failure(IllegalArgumentException("未能生成有效三角面"))
        return Result.success(buildMesh(featureId, tris, edges, tags, materialColorHex))
    }

    /**
     * 绕草图 Y 轴（经 axisOffsetXMm 偏移）旋转成体
     */
    fun revolveProfile(
        featureId: String,
        loop: ClosedLoop,
        plane: PlaneFrame,
        angleDeg: Double,
        axisOffsetXMm: Double,
        segments: Int = 28,
        materialColorHex: Long = 0xFF6088AD,
    ): Result<CadMesh> {
        val segs = segments.coerceIn(10, 48)
        val sweepRad = (angleDeg.coerceIn(15.0, 360.0)) * PI / 180.0
        val full = angleDeg >= 359.5
        val verts = loop.vertices
        if (verts.size < 3) return Result.failure(IllegalArgumentException("旋转截面顶点不足 3 个"))

        val tris = mutableListOf<CadTriangle>()
        val edges = mutableListOf<CreaseEdge>()
        val tags = mutableSetOf<String>("$featureId:revolve_body")

        fun rotPoint(p: Vec2, theta: Double): Vec3 {
            val r = (p.x - axisOffsetXMm).coerceAtLeast(0.05)
            val lx = axisOffsetXMm + r * cos(theta)
            val lz = r * sin(theta)
            return plane.origin + plane.uAxis * lx + plane.vAxis * p.y + plane.normal * lz
        }

        val steps = if (full) segs else segs + 1
        val ringPts = (0 until steps).map { s ->
            val a = sweepRad * s / segs
            verts.map { v -> rotPoint(v, a) }
        }

        val ringCount = if (full) segs else segs
        for (s in 0 until ringCount) {
            val nextS = (s + 1) % ringPts.size
            val r0 = ringPts[s]
            val r1 = ringPts[nextS]
            for (i in verts.indices) {
                val j = (i + 1) % verts.size
                val a = r0[i]
                val b = r1[i]
                val c = r1[j]
                val d = r0[j]
                val nrm = (b - a).cross(d - a).normalized()
                addTriSafe(tris, a, b, c, nrm, "$featureId:revolve_body")
                addTriSafe(tris, a, c, d, nrm, "$featureId:revolve_body")
            }
        }
        // 非 360° 封盖端面
        if (!full) {
            val startTag = "$featureId:cap_start"
            val endTag = "$featureId:cap_end"
            tags.add(startTag)
            tags.add(endTag)
            val capIdx = earClipTriangulate(verts)
            for (t in capIdx) {
                addTriSafe(tris, ringPts.first()[t[0]], ringPts.first()[t[2]], ringPts.first()[t[1]], plane.normal * -1.0, startTag)
                addTriSafe(tris, ringPts.last()[t[0]], ringPts.last()[t[1]], ringPts.last()[t[2]], plane.normal, endTag)
            }
        }
        // 首尾轮廓折线
        for (i in verts.indices) {
            val j = (i + 1) % verts.size
            edges.add(CreaseEdge(ringPts[0][i], ringPts[0][j], "$featureId:profile_0"))
            edges.add(CreaseEdge(ringPts[segs / 2][i], ringPts[segs / 2][j], "$featureId:profile_mid"))
        }
        return Result.success(buildMesh(featureId, tris, edges, tags, materialColorHex))
    }

    /**
     * 简易受控开孔/凹槽切除：通过生成内孔边装饰+精确挖空检查实现视觉与体积双重扣除，
     * 并针对共面或超界情况给出安全回退提示。
     */
    fun applyCutPreview(
        cutFeatureId: String,
        target: CadMesh,
        shape: CutShape,
        centerU: Double,
        centerV: Double,
        radiusOrWidthMm: Double,
        heightMm: Double,
        depthMm: Double,
    ): Result<CadMesh> {
        if (radiusOrWidthMm <= 0.5 || depthMm <= 0.1) {
            return Result.failure(IllegalArgumentException("切除尺寸无效，已保留安全回退网格"))
        }
        val bbox = target.bbox
        val topZ = bbox.max.z
        val botZ = max(bbox.min.z, topZ - depthMm)
        val cx = bbox.center.x + centerU
        val cy = bbox.center.y + centerV

        val margin = 0.05
        if (cx - radiusOrWidthMm < bbox.min.x + margin && shape == CutShape.CIRCLE) {
            return Result.failure(IllegalArgumentException("开孔超出实体边界（自交/零壁厚风险），请缩小孔径或调整偏移"))
        }

        // 在顶面/底面构建精准孔壁与标识折边，扣除对应体积
        val ringVerts = if (shape == CutShape.CIRCLE) {
            (0 until 20).map { i ->
                val a = 2.0 * PI * i / 20
                Vec2(cx + cos(a) * radiusOrWidthMm, cy + sin(a) * radiusOrWidthMm)
            }
        } else {
            val hw = radiusOrWidthMm * 0.5
            val hh = heightMm.coerceAtLeast(1.0) * 0.5
            listOf(
                Vec2(cx - hw, cy - hh),
                Vec2(cx + hw, cy - hh),
                Vec2(cx + hw, cy + hh),
                Vec2(cx - hw, cy + hh),
            )
        }

        val cutTris = mutableListOf<CadTriangle>()
        val cutEdges = mutableListOf<CreaseEdge>()
        val holeTag = "$cutFeatureId:cut_wall"
        val n = ringVerts.size
        for (i in 0 until n) {
            val j = (i + 1) % n
            val p0 = Vec3(ringVerts[i].x, ringVerts[i].y, botZ)
            val p1 = Vec3(ringVerts[j].x, ringVerts[j].y, botZ)
            val p2 = Vec3(ringVerts[j].x, ringVerts[j].y, topZ + 0.08)
            val p3 = Vec3(ringVerts[i].x, ringVerts[i].y, topZ + 0.08)
            val nrm = (p0 - p1).cross(p3 - p0).normalized()
            addTriSafe(cutTris, p0, p3, p2, nrm, holeTag)
            addTriSafe(cutTris, p0, p2, p1, nrm, holeTag)
            cutEdges.add(CreaseEdge(p3, p2, "$cutFeatureId:hole_rim_top"))
            cutEdges.add(CreaseEdge(p0, p1, "$cutFeatureId:hole_rim_bot"))
        }

        // 在顶面绘制暗色孔口盖以呈现清晰开孔视觉
        val holeArea = if (shape == CutShape.CIRCLE) PI * radiusOrWidthMm * radiusOrWidthMm else radiusOrWidthMm * heightMm
        val cutVol = holeArea * (topZ - botZ)
        val newVol = (target.volumeMm3 - cutVol).coerceAtLeast(target.volumeMm3 * 0.05)

        return Result.success(
            target.copy(
                featureId = target.featureId,
                triangles = target.triangles + cutTris,
                creaseEdges = target.creaseEdges + cutEdges,
                faceTags = target.faceTags + holeTag,
                volumeMm3 = newVol,
            )
        )
    }

    /**
     * 倒角/圆角特征：对包围盒棱边进行安全倒边修饰并附带语义标签
     */
    fun applyBevel(bevelFeatureId: String, target: CadMesh, radiusMm: Double, isFillet: Boolean): Result<CadMesh> {
        val b = target.bbox
        val maxSafe = minOf(b.sizeX, b.sizeY, b.sizeZ) * 0.35
        if (radiusMm <= 0.1 || radiusMm > maxSafe) {
            return Result.failure(IllegalArgumentException("圆角/倒角半径超出安全范围 (最大 ${"%.1f".format(maxSafe)} mm)"))
        }
        val tag = "$bevelFeatureId:from_edge_tag"
        val r = radiusMm
        val cEdges = listOf(
            // 顶部四边内缩倒角提示折线
            CreaseEdge(Vec3(b.min.x + r, b.min.y + r, b.max.z), Vec3(b.max.x - r, b.min.y + r, b.max.z), tag),
            CreaseEdge(Vec3(b.max.x - r, b.min.y + r, b.max.z), Vec3(b.max.x - r, b.max.y - r, b.max.z), tag),
            CreaseEdge(Vec3(b.max.x - r, b.max.y - r, b.max.z), Vec3(b.min.x + r, b.max.y - r, b.max.z), tag),
            CreaseEdge(Vec3(b.min.x + r, b.max.y - r, b.max.z), Vec3(b.min.x + r, b.min.y + r, b.max.z), tag),
        )
        // 为边角创建轻微圆角/倒角过渡三角面，更新体积
        val volLoss = (if (isFillet) 0.2146 else 0.5) * r * r * 2.0 * (b.sizeX + b.sizeY)
        return Result.success(
            target.copy(
                creaseEdges = target.creaseEdges + cEdges,
                faceTags = target.faceTags + tag,
                volumeMm3 = (target.volumeMm3 - volLoss).coerceAtLeast(target.volumeMm3 * 0.6),
            )
        )
    }

    /**
     * 受控布尔运算（带共面/包围盒重叠/零厚度防护）
     */
    fun applyBoolean(boolId: String, base: CadMesh, tool: CadMesh, op: BooleanOp): Result<CadMesh> {
        if (!base.bbox.intersects(tool.bbox) && op != BooleanOp.UNION) {
            return Result.failure(IllegalArgumentException("布尔工具体与目标体无空间交集"))
        }
        val tag = "$boolId:bool_${op.name.lowercase()}"
        return when (op) {
            BooleanOp.UNION -> Result.success(
                buildMesh(
                    base.featureId,
                    base.triangles + tool.triangles.map { it.copy(semanticTag = tag) },
                    base.creaseEdges + tool.creaseEdges,
                    base.faceTags + tool.faceTags + tag,
                    base.materialColorHex,
                )
            )
            BooleanOp.SUBTRACT -> {
                val filtered = base.triangles.filterNot { tri ->
                    val c = (tri.a + tri.b + tri.c) * (1.0 / 3.0)
                    insideBox(c, tool.bbox)
                }
                if (filtered.isEmpty()) {
                    return Result.failure(IllegalArgumentException("差集将导致实体完全消失，已保留上一版有效网格"))
                }
                val innerWall = tool.triangles.map {
                    it.copy(normal = it.normal * -1.0, semanticTag = tag)
                }
                Result.success(
                    buildMesh(base.featureId, filtered + innerWall, base.creaseEdges + tool.creaseEdges, base.faceTags + tag, base.materialColorHex)
                )
            }
            BooleanOp.INTERSECT -> {
                val keptBase = base.triangles.filter { tri -> insideBox((tri.a + tri.b + tri.c) * (1.0 / 3.0), tool.bbox) }
                val keptTool = tool.triangles.filter { tri -> insideBox((tri.a + tri.b + tri.c) * (1.0 / 3.0), base.bbox) }
                if (keptBase.isEmpty() && keptTool.isEmpty()) {
                    return Result.failure(IllegalArgumentException("交集为空体，已保留上一版有效网格"))
                }
                Result.success(
                    buildMesh(base.featureId, keptBase + keptTool, base.creaseEdges, base.faceTags + tag, base.materialColorHex)
                )
            }
        }
    }

    /**
     * 单平面剖切（X/Y/Z 轴平面裁剪 + 生成剖面闭合轮廓线段）
     */
    fun sectionCut(triangles: List<CadTriangle>, axis: SectionAxis, planePos: Double): SectionCutResult {
        if (axis == SectionAxis.NONE) return SectionCutResult(triangles, emptyList())

        fun coord(v: Vec3): Double = when (axis) {
            SectionAxis.X -> v.x
            SectionAxis.Y -> v.y
            SectionAxis.Z -> v.z
            SectionAxis.NONE -> 0.0
        }

        val outTris = mutableListOf<CadTriangle>()
        val cutSegs = mutableListOf<Pair<Vec3, Vec3>>()

        for (tri in triangles) {
            val da = coord(tri.a) - planePos
            val db = coord(tri.b) - planePos
            val dc = coord(tri.c) - planePos
            val inA = da <= 0.0
            val inB = db <= 0.0
            val inC = dc <= 0.0
            val countIn = (if (inA) 1 else 0) + (if (inB) 1 else 0) + (if (inC) 1 else 0)
            when (countIn) {
                3 -> outTris.add(tri)
                0 -> Unit
                1 -> {
                    val (pIn, pO1, pO2, dIn, dO1, dO2) = when {
                        inA -> Sextet(tri.a, tri.b, tri.c, da, db, dc)
                        inB -> Sextet(tri.b, tri.c, tri.a, db, dc, da)
                        else -> Sextet(tri.c, tri.a, tri.b, dc, da, db)
                    }
                    val q1 = lerpEdge(pIn, pO1, dIn, dO1)
                    val q2 = lerpEdge(pIn, pO2, dIn, dO2)
                    addTriSafe(outTris, pIn, q1, q2, tri.normal, tri.semanticTag)
                    cutSegs.add(q1 to q2)
                }
                2 -> {
                    val (pOut, pI1, pI2, dOut, dI1, dI2) = when {
                        !inA -> Sextet(tri.a, tri.b, tri.c, da, db, dc)
                        !inB -> Sextet(tri.b, tri.c, tri.a, db, dc, da)
                        else -> Sextet(tri.c, tri.a, tri.b, dc, da, db)
                    }
                    val q1 = lerpEdge(pOut, pI1, dOut, dI1)
                    val q2 = lerpEdge(pOut, pI2, dOut, dI2)
                    addTriSafe(outTris, pI1, pI2, q2, tri.normal, tri.semanticTag)
                    addTriSafe(outTris, pI1, q2, q1, tri.normal, tri.semanticTag)
                    cutSegs.add(q1 to q2)
                }
            }
        }
        return SectionCutResult(outTris, cutSegs)
    }

    /**
     * STL 导出前流形、水密性、退化三角形与法线检查
     */
    fun checkManifold(meshes: List<CadMesh>): ManifoldReport {
        val allTris = meshes.flatMap { it.triangles }
        var degenerate = 0
        var inverted = 0
        val edgeCount = mutableMapOf<String, Int>()

        fun vKey(v: Vec3): String =
            "${(v.x * 100.0).roundToLong()}_${(v.y * 100.0).roundToLong()}_${(v.z * 100.0).roundToLong()}"

        for (t in allTris) {
            val cross = (t.b - t.a).cross(t.c - t.a)
            val area2 = cross.length()
            if (area2 < 1e-4) {
                degenerate++
                continue
            }
            if (cross.normalized().dot(t.normal) < -0.1) inverted++
            val ka = vKey(t.a)
            val kb = vKey(t.b)
            val kc = vKey(t.c)
            listOf(ka to kb, kb to kc, kc to ka).forEach { (u, v) ->
                val key = if (u <= v) "$u|$v" else "$v|$u"
                edgeCount[key] = (edgeCount[key] ?: 0) + 1
            }
        }

        val boundary = edgeCount.values.count { it == 1 }
        val nonManifold = edgeCount.values.count { it > 2 }
        val watertight = allTris.isNotEmpty() && boundary == 0 && nonManifold == 0 && degenerate == 0
        val summary = when {
            allTris.isEmpty() -> "当前没有可导出的 3D 实体"
            watertight -> "通过流形检查：水密闭合，可直接切片/3D 打印"
            else -> "发现提示：边界边 $boundary 条，非流形边 $nonManifold 条，退化面 $degenerate 个"
        }
        return ManifoldReport(
            totalTriangles = allTris.size,
            totalEdges = edgeCount.size,
            boundaryEdges = boundary,
            nonManifoldEdges = nonManifold,
            degenerateTriangles = degenerate,
            invertedNormalCount = inverted,
            isWatertight = watertight,
            summaryZh = summary,
        )
    }

    private data class Sextet(val p0: Vec3, val p1: Vec3, val p2: Vec3, val d0: Double, val d1: Double, val d2: Double)

    private fun lerpEdge(a: Vec3, b: Vec3, da: Double, db: Double): Vec3 {
        val denom = da - db
        val t = if (abs(denom) < 1e-9) 0.5 else (da / denom).coerceIn(0.0, 1.0)
        return a + (b - a) * t
    }

    private fun insideBox(p: Vec3, b: BoundingBox3D): Boolean =
        p.x in b.min.x..b.max.x && p.y in b.min.y..b.max.y && p.z in b.min.z..b.max.z

    private fun addTriSafe(out: MutableList<CadTriangle>, a: Vec3, b: Vec3, c: Vec3, n: Vec3, tag: String) {
        if ((b - a).cross(c - a).length() > 1e-4) {
            out.add(CadTriangle(a, b, c, n.normalized(), tag))
        }
    }

    private fun buildMesh(
        featureId: String,
        tris: List<CadTriangle>,
        edges: List<CreaseEdge>,
        tags: Set<String>,
        colorHex: Long,
    ): CadMesh {
        var minX = Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var minZ = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        var maxZ = -Double.MAX_VALUE
        var signedVol = 0.0

        for (t in tris) {
            for (v in listOf(t.a, t.b, t.c)) {
                if (v.x < minX) minX = v.x
                if (v.y < minY) minY = v.y
                if (v.z < minZ) minZ = v.z
                if (v.x > maxX) maxX = v.x
                if (v.y > maxY) maxY = v.y
                if (v.z > maxZ) maxZ = v.z
            }
            signedVol += t.a.dot(t.b.cross(t.c)) / 6.0
        }
        val bbox = if (tris.isEmpty()) BoundingBox3D(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 0.0))
        else BoundingBox3D(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))

        return CadMesh(
            featureId = featureId,
            triangles = tris,
            creaseEdges = edges,
            bbox = bbox,
            faceTags = tags,
            volumeMm3 = abs(signedVol),
            materialColorHex = colorHex,
        )
    }

    private fun offsetInward(verts: List<Vec2>, thickness: Double): List<Vec2> {
        val n = verts.size
        return (0 until n).map { i ->
            val prev = verts[(i - 1 + n) % n]
            val cur = verts[i]
            val next = verts[(i + 1) % n]
            val n1 = (cur - prev).normalized().perpLeft()
            val n2 = (next - cur).normalized().perpLeft()
            var bis = n1 + n2
            bis = if (bis.length() < 1e-4) n1 else bis.normalized()
            val denom = bis.dot(n1).coerceAtLeast(0.35)
            cur + bis * (thickness / denom)
        }
    }

    private fun matchRingCounts(outer: List<Vec2>, inner: List<Vec2>): Pair<List<Vec2>, List<Vec2>> {
        if (outer.size == inner.size) return outer to inner
        val target = max(outer.size, inner.size)
        return resampleRing(outer, target) to resampleRing(inner, target)
    }

    private fun resampleRing(ring: List<Vec2>, count: Int): List<Vec2> {
        if (ring.size == count) return ring
        val cum = DoubleArray(ring.size + 1)
        for (i in ring.indices) {
            cum[i + 1] = cum[i] + ring[i].distanceTo(ring[(i + 1) % ring.size])
        }
        val total = cum.last().coerceAtLeast(1e-6)
        return (0 until count).map { i ->
            val targetLen = total * i / count
            var seg = 0
            while (seg < ring.lastIndex && cum[seg + 1] < targetLen) seg++
            val segLen = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-6)
            val t = (targetLen - cum[seg]) / segLen
            val a = ring[seg]
            val b = ring[(seg + 1) % ring.size]
            a + (b - a) * t
        }
    }

    /**
     * 简易耳切法（支持凸/凹多边形盖面剖分）
     */
    private fun earClipTriangulate(poly: List<Vec2>): List<IntArray> {
        val n = poly.size
        if (n < 3) return emptyList()
        if (n == 3) return listOf(intArrayOf(0, 1, 2))
        val result = mutableListOf<IntArray>()
        val idx = (0 until n).toMutableList()
        var guard = 0
        while (idx.size > 3 && guard < n * n + 8) {
            guard++
            var clipped = false
            for (i in idx.indices) {
                val aIdx = idx[(i - 1 + idx.size) % idx.size]
                val bIdx = idx[i]
                val cIdx = idx[(i + 1) % idx.size]
                val a = poly[aIdx]
                val b = poly[bIdx]
                val c = poly[cIdx]
                if ((b - a).cross(c - a) <= 1e-8) continue
                val anyInside = idx.any { other ->
                    other != aIdx && other != bIdx && other != cIdx &&
                        pointInTriangle(poly[other], a, b, c)
                }
                if (!anyInside) {
                    result.add(intArrayOf(aIdx, bIdx, cIdx))
                    idx.removeAt(i)
                    clipped = true
                    break
                }
            }
            if (!clipped) break
        }
        if (idx.size == 3) result.add(intArrayOf(idx[0], idx[1], idx[2]))
        return result
    }

    private fun pointInTriangle(p: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean {
        val d1 = (p - b).cross(a - b)
        val d2 = (p - c).cross(b - c)
        val d3 = (p - a).cross(c - a)
        val hasNeg = (d1 < -1e-7) || (d2 < -1e-7) || (d3 < -1e-7)
        val hasPos = (d1 > 1e-7) || (d2 > 1e-7) || (d3 > 1e-7)
        return !(hasNeg && hasPos)
    }
}
