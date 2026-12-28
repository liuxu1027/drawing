package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CadDatabase
import com.example.data.CadRepository
import com.example.data.ProjectEntity
import com.example.export.CadExporters
import com.example.export.ExportFormat
import com.example.history.UndoHistoryManager
import com.example.kernel.BasePlane
import com.example.kernel.BooleanOp
import com.example.kernel.CadMesh
import com.example.kernel.CadTemplateId
import com.example.kernel.Circle2D
import com.example.kernel.ConstraintKind
import com.example.kernel.CutShape
import com.example.kernel.FaceRef
import com.example.kernel.FeatureKind
import com.example.kernel.FeatureNode
import com.example.kernel.FeatureParams
import com.example.kernel.FeatureTreeEngine
import com.example.kernel.Line2D
import com.example.kernel.ManifoldReport
import com.example.kernel.MeshKernel
import com.example.kernel.Point2D
import com.example.kernel.ProjectDocument
import com.example.kernel.ProjectTemplates
import com.example.kernel.RebuildOutput
import com.example.kernel.SectionAxis
import com.example.kernel.SketchAttachment
import com.example.kernel.SketchConstraint
import com.example.kernel.SketchDoc
import com.example.kernel.SketchOps
import com.example.kernel.UnitSystem
import com.example.kernel.Vec2
import com.example.kernel.newId
import com.example.render.Camera3DState
import com.example.render.CameraPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WorkspaceMode(val labelZh: String) {
    SKETCH_2D("2D 草图"),
    MODEL_3D("3D 模型"),
}

enum class SketchTool(val labelZh: String) {
    SELECT("选择"),
    LINE("直线"),
    RECT("矩形"),
    CIRCLE("圆"),
    POLYGON("多边形"),
    OFFSET("偏移"),
    TRIM("修剪"),
    EXTEND("延伸"),
    CALIBRATE("底图标定"),
}

enum class InspectorTab(val labelZh: String) {
    MODEL("建模"),
    CONSTRAINTS("约束"),
    TREE("特征树"),
    BOM("清单"),
}

data class KeypadTarget(
    val titleZh: String,
    val initialMm: Double,
    val unit: UnitSystem,
    val onConfirmMm: (Double) -> Unit,
)

data class CadUiState(
    val inWorkspace: Boolean = false,
    val darkBlueprint: Boolean = true,
    val project: ProjectDocument? = null,
    val rebuild: RebuildOutput? = null,
    val recoveryBanner: Pair<String, ProjectDocument>? = null,
    val workspaceMode: WorkspaceMode = WorkspaceMode.MODEL_3D,
    val activeTool: SketchTool = SketchTool.SELECT,
    val inspectorTab: InspectorTab = InspectorTab.MODEL,
    val inspectorExpanded: Boolean = true,
    val camera: Camera3DState = Camera3DState(),
    val sketchScalePxPerMm: Float = 2.6f,
    val sketchPan: Offset = Offset.Zero,
    val enableGridSnap: Boolean = true,
    val enableOrthoSnap: Boolean = true,
    val showDimensions: Boolean = true,
    val showConstraints: Boolean = true,
    val selectedEntityId: String? = null,
    val selectedConstraintId: String? = null,
    val selectedFaceTag: String? = null,
    val sectionAxis: SectionAxis = SectionAxis.NONE,
    val sectionPosMm: Float = 0f,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String? = null,
    val redoLabel: String? = null,
    val undoCount: Int = 0,
    val keypadTarget: KeypadTarget? = null,
    val showExportSheet: Boolean = false,
    val pendingManifoldReport: ManifoldReport? = null,
    val toastMessage: String? = null,
    val lodWarning: Boolean = false,
    val underlayBitmap: Bitmap? = null,
    val calibPtA: Vec2? = null,
    val calibPtB: Vec2? = null,
    val isolatedFeatureId: String? = null,
    val lastSavedLabel: String = "未保存",
)

class CadViewModel(app: Application) : AndroidViewModel(app) {
    private val db = CadDatabase.getInstance(app)
    private val repo = CadRepository(db)
    private val history = UndoHistoryManager(maxSteps = 80)
    private var previousValidMeshes: Map<String, CadMesh> = emptyMap()
    private var autosaveJob: Job? = null

    val savedProjects: StateFlow<List<ProjectEntity>> = repo.allProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(CadUiState())
    val uiState: StateFlow<CadUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repo.seedDefaultProjectIfEmpty()
            val recovery = repo.findUncommittedRecovery()
            if (recovery != null) {
                _uiState.update { it.copy(recoveryBanner = recovery) }
            }
        }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(darkBlueprint = !it.darkBlueprint) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun openFromTemplate(templateId: CadTemplateId) {
        val doc = ProjectTemplates.createFromTemplate(templateId)
        history.clear()
        previousValidMeshes = emptyMap()
        val startMode = if (templateId == CadTemplateId.BLANK) WorkspaceMode.SKETCH_2D else WorkspaceMode.MODEL_3D
        loadDocumentIntoWorkspace(doc, startMode)
        viewModelScope.launch { repo.saveProject(doc) }
    }

    fun openSavedProject(projectId: String) {
        viewModelScope.launch {
            val doc = repo.loadProject(projectId)
            if (doc != null) {
                history.clear()
                previousValidMeshes = emptyMap()
                loadDocumentIntoWorkspace(doc, WorkspaceMode.MODEL_3D)
            } else {
                showToast("无法读取工程快照，文件可能已损坏")
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repo.deleteProject(projectId)
            showToast("已删除工程")
        }
    }

    fun acceptRecovery() {
        val pair = _uiState.value.recoveryBanner ?: return
        history.clear()
        previousValidMeshes = emptyMap()
        loadDocumentIntoWorkspace(pair.second, WorkspaceMode.MODEL_3D)
        _uiState.update { it.copy(recoveryBanner = null, toastMessage = "已恢复至崩溃前状态：${pair.first}") }
        viewModelScope.launch { repo.saveProject(pair.second) }
    }

    fun dismissRecovery() {
        val pair = _uiState.value.recoveryBanner ?: return
        _uiState.update { it.copy(recoveryBanner = null) }
        viewModelScope.launch { repo.dismissRecovery(pair.second.projectId) }
    }

    fun returnToHub() {
        val cur = _uiState.value.project
        if (cur != null) {
            viewModelScope.launch { repo.saveProject(cur) }
        }
        _uiState.update { it.copy(inWorkspace = false, keypadTarget = null, showExportSheet = false) }
    }

    private fun loadDocumentIntoWorkspace(doc: ProjectDocument, mode: WorkspaceMode) {
        val rebuild = FeatureTreeEngine.rebuild(doc, emptyMap())
        previousValidMeshes = rebuild.featureStates.mapNotNull { (k, v) -> (v.mesh ?: v.lastValidMesh)?.let { k to it } }.toMap()
        _uiState.update {
            it.copy(
                inWorkspace = true,
                project = doc,
                rebuild = rebuild,
                workspaceMode = mode,
                activeTool = SketchTool.SELECT,
                selectedEntityId = null,
                selectedConstraintId = null,
                selectedFaceTag = null,
                isolatedFeatureId = null,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoLabel = history.nextUndoLabel,
                redoLabel = history.nextRedoLabel,
                undoCount = history.undoCount,
                lodWarning = rebuild.totalTriangles > FeatureTreeEngine.LOD_WARN_TRIANGLES,
                lastSavedLabel = "已同步",
            )
        }
    }

    // ==================== 核心提交与混合撤销 ====================

    private fun commitProject(
        newDoc: ProjectDocument,
        label: String,
        coalesceKey: String? = null,
        saveCheckpoint: Boolean = false,
    ) {
        val oldDoc = _uiState.value.project ?: return
        if (saveCheckpoint) {
            viewModelScope.launch { repo.createCheckpoint(oldDoc, "检查点: $label") }
        }
        history.record(label, oldDoc, newDoc, coalesceKey)
        applyDocument(newDoc)
        viewModelScope.launch { repo.appendWal(newDoc, label) }
        scheduleAutosave(newDoc)
    }

    private fun applyDocument(doc: ProjectDocument) {
        val rebuild = FeatureTreeEngine.rebuild(doc, previousValidMeshes)
        previousValidMeshes = rebuild.featureStates.mapNotNull { (k, v) -> (v.mesh ?: v.lastValidMesh)?.let { k to it } }.toMap()
        _uiState.update {
            it.copy(
                project = doc,
                rebuild = rebuild,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoLabel = history.nextUndoLabel,
                redoLabel = history.nextRedoLabel,
                undoCount = history.undoCount,
                lodWarning = rebuild.totalTriangles > FeatureTreeEngine.LOD_WARN_TRIANGLES,
                lastSavedLabel = "自动保存中…",
            )
        }
    }

    private fun scheduleAutosave(doc: ProjectDocument) {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(900)
            repo.saveProject(doc)
            _uiState.update { it.copy(lastSavedLabel = "已自动存盘") }
        }
    }

    fun saveNow() {
        val doc = _uiState.value.project ?: return
        viewModelScope.launch {
            repo.saveProject(doc)
            _uiState.update { it.copy(lastSavedLabel = "已手动保存", toastMessage = "工程已保存至本地库") }
        }
    }

    fun undo() {
        val prev = history.undo() ?: return
        applyDocument(prev)
        showToast("已撤销")
    }

    fun redo() {
        val next = history.redo() ?: return
        applyDocument(next)
        showToast("已重做")
    }

    // ==================== 视图 / 工具 / 面板状态 ====================

    fun setWorkspaceMode(mode: WorkspaceMode) {
        _uiState.update { it.copy(workspaceMode = mode, selectedFaceTag = null) }
    }

    fun setSketchTool(tool: SketchTool) {
        _uiState.update {
            it.copy(
                activeTool = tool,
                workspaceMode = WorkspaceMode.SKETCH_2D,
                calibPtA = if (tool == SketchTool.CALIBRATE) null else it.calibPtA,
                calibPtB = if (tool == SketchTool.CALIBRATE) null else it.calibPtB,
            )
        }
    }

    fun setInspectorTab(tab: InspectorTab) {
        _uiState.update { it.copy(inspectorTab = tab, inspectorExpanded = true) }
    }

    fun toggleInspectorExpanded() {
        _uiState.update { it.copy(inspectorExpanded = !it.inspectorExpanded) }
    }

    fun setCameraPreset(preset: CameraPreset) {
        _uiState.update { it.copy(camera = it.camera.withPreset(preset), workspaceMode = WorkspaceMode.MODEL_3D) }
    }

    fun toggleProjection() {
        _uiState.update {
            val ortho = !it.camera.orthographic
            it.copy(
                camera = it.camera.copy(orthographic = ortho),
                toastMessage = if (ortho) "已切换至正交投影" else "已切换至透视投影",
            )
        }
    }

    fun orbitCamera(dx: Float, dy: Float) {
        _uiState.update {
            val nextYaw = (it.camera.yawDeg - dx * 0.42) % 360.0
            val nextPitch = (it.camera.pitchDeg + dy * 0.36).coerceIn(-85.0, 89.5)
            it.copy(camera = it.camera.copy(yawDeg = nextYaw, pitchDeg = nextPitch, activePresetLabel = "自由视角"))
        }
    }

    fun zoomAndPanCamera(zoomDelta: Float, panDelta: Offset) {
        _uiState.update {
            it.copy(
                camera = it.camera.copy(
                    zoom = (it.camera.zoom * zoomDelta).coerceIn(0.45f, 8.5f),
                    panX = it.camera.panX + panDelta.x,
                    panY = it.camera.panY + panDelta.y,
                )
            )
        }
    }

    fun zoomAndPanSketch(zoomDelta: Float, panDelta: Offset) {
        _uiState.update {
            it.copy(
                sketchScalePxPerMm = (it.sketchScalePxPerMm * zoomDelta).coerceIn(0.5f, 16f),
                sketchPan = it.sketchPan + panDelta,
            )
        }
    }

    fun toggleGridSnap() = _uiState.update { it.copy(enableGridSnap = !it.enableGridSnap) }
    fun toggleOrthoSnap() = _uiState.update { it.copy(enableOrthoSnap = !it.enableOrthoSnap) }
    fun toggleDimensions() = _uiState.update { it.copy(showDimensions = !it.showDimensions) }
    fun toggleConstraints() = _uiState.update { it.copy(showConstraints = !it.showConstraints) }

    fun setSectionAxis(axis: SectionAxis) {
        _uiState.update { it.copy(sectionAxis = axis, workspaceMode = WorkspaceMode.MODEL_3D) }
    }

    fun setSectionPos(posMm: Float) {
        _uiState.update { it.copy(sectionPosMm = posMm) }
    }

    fun setUnitSystem(unit: UnitSystem) {
        val doc = _uiState.value.project ?: return
        commitProject(doc.copy(unitSystem = unit), "切换显示单位 ${unit.symbol}")
        showToast("已切换显示单位为 ${unit.labelZh}（内核基准保持 mm）")
    }

    // ==================== 2D 草图编辑操作 ====================

    private fun updateActiveSketch(label: String, coalesceKey: String? = null, transform: (SketchDoc) -> SketchDoc) {
        val doc = _uiState.value.project ?: return
        val sk = doc.activeSketch() ?: return
        val updated = transform(sk)
        if (updated == sk) return
        val newDoc = doc.copy(sketches = doc.sketches.map { if (it.id == sk.id) updated else it })
        commitProject(newDoc, label, coalesceKey = coalesceKey)
    }

    fun addLineSegment(start: Vec2, end: Vec2) {
        if (start.distanceTo(end) < 0.8) return
        updateActiveSketch("绘制直线") { sk ->
            val p1 = findOrCreatePoint(sk, start)
            val sk1 = p1.second
            val p2 = findOrCreatePoint(sk1, end)
            val sk2 = p2.second
            val ln = Line2D(newId("ln"), p1.first, p2.first)
            sk2.copy(entities = sk2.entities + ln)
        }
    }

    fun addRectangle(a: Vec2, b: Vec2) {
        updateActiveSketch("绘制矩形") { sk -> SketchOps.addRectangle(sk, a, b) }
    }

    fun addCircle(center: Vec2, radiusMm: Double) {
        if (radiusMm < 1.0) return
        updateActiveSketch("绘制圆") { sk ->
            val (cid, sk1) = findOrCreatePoint(sk, center)
            val cir = Circle2D(newId("cir"), cid, radiusMm)
            sk1.copy(
                entities = sk1.entities + cir,
                constraints = sk1.constraints + SketchConstraint(newId("cs"), ConstraintKind.RADIUS, listOf(cir.id), radiusMm),
            )
        }
    }

    fun addPolygon(center: Vec2, radiusMm: Double, sides: Int = 6) {
        updateActiveSketch("绘制正${sides}边形") { sk -> SketchOps.addRegularPolygon(sk, center, radiusMm, sides) }
    }

    fun handleSketchTap(world: Vec2, toleranceMm: Double) {
        val state = _uiState.value
        val sk = state.project?.activeSketch() ?: return

        if (state.activeTool == SketchTool.CALIBRATE) {
            if (state.calibPtA == null) {
                _uiState.update { it.copy(calibPtA = world, toastMessage = "已设定标定点 A，请点选标定点 B") }
            } else {
                val ptA = state.calibPtA
                val pxDist = ptA.distanceTo(world).coerceAtLeast(1.0)
                _uiState.update {
                    it.copy(
                        calibPtB = world,
                        keypadTarget = KeypadTarget(
                            titleZh = "输入 A-B 实际距离",
                            initialMm = state.project.underlay.realDistanceMm,
                            unit = state.project.unitSystem,
                            onConfirmMm = { realMm -> applyUnderlayCalibration(ptA, world, pxDist, realMm) },
                        )
                    )
                }
            }
            return
        }

        val hitId = SketchOps.hitTestEntity(sk, world, toleranceMm)
        when (state.activeTool) {
            SketchTool.SELECT -> _uiState.update { it.copy(selectedEntityId = hitId) }
            SketchTool.OFFSET -> {
                if (hitId != null && sk.lineById(hitId) != null) {
                    _uiState.update {
                        it.copy(
                            selectedEntityId = hitId,
                            keypadTarget = KeypadTarget(
                                titleZh = "直线偏移距离",
                                initialMm = 12.0,
                                unit = state.project.unitSystem,
                                onConfirmMm = { dist ->
                                    updateActiveSketch("偏移直线") { s -> SketchOps.offsetLine(s, hitId, dist) }
                                }
                            )
                        )
                    }
                } else {
                    val loop = state.rebuild?.sketchCaches?.get(sk.id)?.closedLoops?.firstOrNull()
                    if (loop != null) {
                        _uiState.update {
                            it.copy(
                                keypadTarget = KeypadTarget(
                                    titleZh = "闭合轮廓等距偏移",
                                    initialMm = 6.0,
                                    unit = state.project.unitSystem,
                                    onConfirmMm = { dist ->
                                        updateActiveSketch("偏移轮廓") { s -> SketchOps.offsetClosedLoop(s, loop, dist) }
                                    }
                                )
                            )
                        }
                    } else showToast("请先点选直线或存在闭合环")
                }
            }
            SketchTool.TRIM -> {
                if (hitId != null && sk.lineById(hitId) != null) {
                    updateActiveSketch("修剪直线") { s -> SketchOps.trimLineAtNearestIntersection(s, hitId, world) }
                } else showToast("请点击待修剪直线段靠近交点的一端")
            }
            SketchTool.EXTEND -> {
                if (hitId != null && sk.lineById(hitId) != null) {
                    updateActiveSketch("延伸直线") { s -> SketchOps.extendLineToNearest(s, hitId, world) }
                } else showToast("请点击待延伸直线段端点")
            }
            else -> Unit
        }
    }

    fun applyConstraintToSelected(kind: ConstraintKind) {
        val state = _uiState.value
        val doc = state.project ?: return
        val sk = doc.activeSketch() ?: return
        val selId = state.selectedEntityId
        if (selId == null) {
            showToast("请先在画布中点选图元")
            return
        }
        when (kind) {
            ConstraintKind.HORIZONTAL, ConstraintKind.VERTICAL -> {
                if (sk.lineById(selId) == null) { showToast("请选择一条直线"); return }
                updateActiveSketch("添加${kind.labelZh}约束") { s ->
                    s.copy(constraints = s.constraints + SketchConstraint(newId("cs"), kind, listOf(selId)))
                }
            }
            ConstraintKind.DISTANCE -> {
                val ln = sk.lineById(selId) ?: run { showToast("请选择一条直线"); return }
                val a = sk.pointById(ln.startId)?.toVec2() ?: return
                val b = sk.pointById(ln.endId)?.toVec2() ?: return
                val curLen = a.distanceTo(b)
                _uiState.update {
                    it.copy(
                        keypadTarget = KeypadTarget("设置线段长度", curLen, doc.unitSystem) { targetMm ->
                            updateActiveSketch("添加长度尺寸") { s ->
                                val existing = s.constraints.firstOrNull { it.kind == ConstraintKind.DISTANCE && selId in it.targetIds }
                                if (existing != null) {
                                    s.copy(constraints = s.constraints.map { if (it.id == existing.id) it.copy(value = targetMm) else it })
                                } else {
                                    s.copy(constraints = s.constraints + SketchConstraint(newId("cs"), ConstraintKind.DISTANCE, listOf(selId), targetMm))
                                }
                            }
                        }
                    )
                }
            }
            ConstraintKind.RADIUS -> {
                val cir = sk.circleById(selId) ?: run { showToast("请选择一个圆"); return }
                _uiState.update {
                    it.copy(
                        keypadTarget = KeypadTarget("设置圆半径", cir.radiusMm, doc.unitSystem) { targetMm ->
                            updateActiveSketch("修改圆半径") { s ->
                                s.copy(
                                    entities = s.entities.map { if (it is Circle2D && it.id == cir.id) it.copy(radiusMm = targetMm) else it },
                                    constraints = s.constraints.map { if (it.kind == ConstraintKind.RADIUS && cir.id in it.targetIds) it.copy(value = targetMm) else it },
                                )
                            }
                        }
                    )
                }
            }
            else -> showToast("已标记约束类型：${kind.labelZh}（请继续选择第二条图元）")
        }
    }

    fun openConstraintKeypad(constraint: SketchConstraint) {
        val doc = _uiState.value.project ?: return
        val value = constraint.value ?: return
        val isAngle = constraint.kind == ConstraintKind.ANGLE
        _uiState.update {
            it.copy(
                selectedConstraintId = constraint.id,
                keypadTarget = KeypadTarget(
                    titleZh = if (isAngle) "编辑角度 (°)" else "编辑${constraint.kind.labelZh}",
                    initialMm = value,
                    unit = if (isAngle) UnitSystem.MM else doc.unitSystem,
                    onConfirmMm = { newVal ->
                        updateActiveSketch("修改约束 ${constraint.kind.labelZh}") { s ->
                            s.copy(constraints = s.constraints.map { if (it.id == constraint.id) it.copy(value = newVal) else it })
                        }
                    }
                )
            )
        }
    }

    fun deleteConstraint(constraintId: String) {
        updateActiveSketch("删除约束") { s -> s.copy(constraints = s.constraints.filterNot { it.id == constraintId }) }
    }

    fun closeOpenGap(pointAId: String, pointBId: String) {
        updateActiveSketch("自动闭合断口") { s ->
            s.copy(constraints = s.constraints + SketchConstraint(newId("cs"), ConstraintKind.COINCIDENT, listOf(pointAId, pointBId)))
        }
        showToast("已添加重合约束并闭合断口")
    }

    private fun findOrCreatePoint(sketch: SketchDoc, target: Vec2): Pair<String, SketchDoc> {
        val existing = sketch.points().firstOrNull { it.toVec2().distanceTo(target) <= 1.2 }
        if (existing != null) return existing.id to sketch
        val pt = Point2D(newId("pt"), target.x, target.y)
        return pt.id to sketch.copy(entities = sketch.entities + pt)
    }

    // ==================== 2D → 3D 建模与特征树操作 ====================

    fun extrudeActiveSketch(depthMm: Double = 60.0, symmetric: Boolean = false, wallThicknessMm: Double = 0.0) {
        val doc = _uiState.value.project ?: return
        val sk = doc.activeSketch() ?: return
        val cache = _uiState.value.rebuild?.sketchCaches?.get(sk.id)
        if (cache == null || cache.closedLoops.isEmpty()) {
            showToast("当前草图无闭合轮廓，请检查红圈断口后再拉伸")
            return
        }
        val skNode = doc.features.firstOrNull { (it.params as? FeatureParams.SketchParams)?.sketchId == sk.id }
        val extNode = FeatureNode(
            id = newId("ft_ext"),
            name = if (wallThicknessMm > 0) "管材拉伸 t=${wallThicknessMm.toInt()} L=${depthMm.toInt()}" else "拉伸 L=${depthMm.toInt()}",
            kind = FeatureKind.EXTRUDE,
            dependencies = listOfNotNull(skNode?.id),
            params = FeatureParams.ExtrudeParams(
                sketchId = sk.id,
                depthMm = depthMm,
                symmetric = symmetric,
                wallThicknessMm = wallThicknessMm,
            ),
        )
        commitProject(doc.copy(features = doc.features + extNode, activeRollbackIndex = -1), "新建拉伸特征")
        _uiState.update { it.copy(workspaceMode = WorkspaceMode.MODEL_3D, toastMessage = "已生成 3D 拉伸实体") }
    }

    fun revolveActiveSketch(angleDeg: Double = 360.0) {
        val doc = _uiState.value.project ?: return
        val sk = doc.activeSketch() ?: return
        val skNode = doc.features.firstOrNull { (it.params as? FeatureParams.SketchParams)?.sketchId == sk.id }
        val node = FeatureNode(
            id = newId("ft_rev"),
            name = "旋转体 ${angleDeg.toInt()}°",
            kind = FeatureKind.REVOLVE,
            dependencies = listOfNotNull(skNode?.id),
            params = FeatureParams.RevolveParams(sketchId = sk.id, angleDeg = angleDeg, axisOffsetXMm = -45.0),
        )
        commitProject(doc.copy(features = doc.features + node, activeRollbackIndex = -1), "新建旋转特征")
        _uiState.update { it.copy(workspaceMode = WorkspaceMode.MODEL_3D) }
    }

    fun addCutHoleFeature(shape: CutShape = CutShape.CIRCLE, radiusOrWidthMm: Double = 10.0) {
        val doc = _uiState.value.project ?: return
        val target = doc.features.lastOrNull { it.kind == FeatureKind.EXTRUDE && !it.suppressed } ?: run {
            showToast("请先创建一个拉伸实体")
            return
        }
        val ref = FaceRef(target.id, "${target.id}:cap_top")
        val node = FeatureNode(
            id = newId("ft_cut"),
            name = if (shape == CutShape.CIRCLE) "开圆孔 R${radiusOrWidthMm.toInt()}" else "开矩形槽",
            kind = FeatureKind.CUT_EXTRUDE,
            dependencies = listOf(target.id),
            params = FeatureParams.CutExtrudeParams(
                targetFeatureId = target.id,
                targetFaceRef = ref,
                shape = shape,
                radiusOrWidthMm = radiusOrWidthMm,
                heightMm = radiusOrWidthMm * 1.6,
                depthMm = 30.0,
            ),
            referencedFaces = listOf(ref),
        )
        commitProject(doc.copy(features = doc.features + node, activeRollbackIndex = -1), "添加切除开孔", saveCheckpoint = true)
        _uiState.update { it.copy(workspaceMode = WorkspaceMode.MODEL_3D) }
    }

    fun addBevelFeature(isFillet: Boolean, radiusMm: Double = 3.0) {
        val doc = _uiState.value.project ?: return
        val target = doc.features.lastOrNull { it.kind == FeatureKind.EXTRUDE && !it.suppressed } ?: run {
            showToast("请先创建一个拉伸实体")
            return
        }
        val label = if (isFillet) "圆角 R$radiusMm" else "倒角 C$radiusMm"
        val node = FeatureNode(
            id = newId("ft_bev"),
            name = label,
            kind = if (isFillet) FeatureKind.FILLET else FeatureKind.CHAMFER,
            dependencies = listOf(target.id),
            params = FeatureParams.BevelParams(target.id, "${target.id}:cap_top", radiusMm, isFillet),
        )
        commitProject(doc.copy(features = doc.features + node, activeRollbackIndex = -1), "添加$label")
        _uiState.update { it.copy(workspaceMode = WorkspaceMode.MODEL_3D) }
    }

    fun addBooleanFeature(op: BooleanOp) {
        val doc = _uiState.value.project ?: return
        val solids = doc.features.filter { (it.kind == FeatureKind.EXTRUDE || it.kind == FeatureKind.REVOLVE) && !it.suppressed }
        if (solids.size < 2) {
            showToast("受控布尔运算至少需要 2 个独立实体")
            return
        }
        val base = solids[solids.size - 2]
        val tool = solids.last()
        val node = FeatureNode(
            id = newId("ft_bool"),
            name = "布尔${op.labelZh}",
            kind = FeatureKind.BOOLEAN,
            dependencies = listOf(base.id, tool.id),
            params = FeatureParams.BooleanParams(base.id, tool.id, op),
        )
        // 布尔重操作前自动写入关键帧检查点
        commitProject(doc.copy(features = doc.features + node, activeRollbackIndex = -1), "执行布尔${op.labelZh}", saveCheckpoint = true)
    }

    fun newSketchOnTopFace() {
        val doc = _uiState.value.project ?: return
        val target = doc.features.lastOrNull { it.kind == FeatureKind.EXTRUDE && !it.suppressed }
        val mesh = target?.let { _uiState.value.rebuild?.featureStates?.get(it.id)?.mesh }
        val offset = mesh?.bbox?.max?.z ?: 0.0
        val faceRef = target?.let { FaceRef(it.id, "${it.id}:cap_top") }
        val newSk = SketchDoc(
            id = newId("sk"),
            name = if (faceRef != null) "面级草图 (顶面)" else "新草图",
            attachment = SketchAttachment(BasePlane.XY, offsetMm = offset, faceRef = faceRef),
        )
        val skNode = FeatureNode(
            id = newId("ft_sk"),
            name = newSk.name,
            kind = FeatureKind.SKETCH,
            dependencies = listOfNotNull(target?.id),
            params = FeatureParams.SketchParams(newSk.id),
            referencedFaces = listOfNotNull(faceRef),
        )
        commitProject(
            doc.copy(
                sketches = doc.sketches + newSk,
                features = doc.features + skNode,
                activeSketchId = newSk.id,
                activeRollbackIndex = -1,
            ),
            "新建面级草图",
        )
        _uiState.update { it.copy(workspaceMode = WorkspaceMode.SKETCH_2D, activeTool = SketchTool.RECT) }
    }

    fun toggleFeatureSuppressed(featureId: String) {
        val doc = _uiState.value.project ?: return
        commitProject(
            doc.copy(features = doc.features.map { if (it.id == featureId) it.copy(suppressed = !it.suppressed) else it }),
            "切换特征抑制状态",
        )
    }

    fun toggleFeatureVisible(featureId: String) {
        val doc = _uiState.value.project ?: return
        commitProject(
            doc.copy(features = doc.features.map { if (it.id == featureId) it.copy(visible = !it.visible) else it }),
            "切换构件显隐",
        )
    }

    fun isolateFeature(featureId: String) {
        val doc = _uiState.value.project ?: return
        val currentlyIsolated = _uiState.value.isolatedFeatureId == featureId
        val nextIsolated = if (currentlyIsolated) null else featureId
        val updated = doc.features.map { f ->
            if (nextIsolated == null) f.copy(visible = true)
            else f.copy(visible = (f.id == nextIsolated || f.kind == FeatureKind.SKETCH))
        }
        _uiState.update { it.copy(isolatedFeatureId = nextIsolated) }
        commitProject(doc.copy(features = updated), if (nextIsolated == null) "取消隔离" else "隔离显示构件")
    }

    fun setRollbackIndex(index: Int) {
        val doc = _uiState.value.project ?: return
        val clamped = if (index >= doc.features.lastIndex) -1 else index.coerceAtLeast(0)
        commitProject(doc.copy(activeRollbackIndex = clamped), "移动历史回退游标", coalesceKey = "rollback")
    }

    fun updateFeatureDepth(featureId: String) {
        val doc = _uiState.value.project ?: return
        val node = doc.features.firstOrNull { it.id == featureId } ?: return
        val ext = node.params as? FeatureParams.ExtrudeParams ?: return
        _uiState.update {
            it.copy(
                keypadTarget = KeypadTarget("修改拉伸厚度", ext.depthMm, doc.unitSystem) { newDepth ->
                    commitProject(
                        doc.copy(
                            features = doc.features.map { f ->
                                if (f.id == featureId) f.copy(params = ext.copy(depthMm = newDepth.coerceAtLeast(1.0))) else f
                            }
                        ),
                        "修改拉伸厚度",
                    )
                }
            )
        }
    }

    fun updateFeatureMaterial(featureId: String, materialId: String) {
        val doc = _uiState.value.project ?: return
        commitProject(
            doc.copy(features = doc.features.map { if (it.id == featureId) it.copy(materialId = materialId) else it }),
            "更改构件材质",
        )
    }

    fun updateFeatureNote(featureId: String, note: String) {
        val doc = _uiState.value.project ?: return
        commitProject(
            doc.copy(features = doc.features.map { if (it.id == featureId) it.copy(note = note) else it }),
            "更新构件备注",
        )
    }

    fun activateSketch(sketchId: String) {
        val doc = _uiState.value.project ?: return
        _uiState.update { it.copy(project = doc.copy(activeSketchId = sketchId), workspaceMode = WorkspaceMode.SKETCH_2D) }
    }

    fun openExtrudeKeypad() {
        val doc = _uiState.value.project ?: return
        _uiState.update {
            it.copy(
                keypadTarget = KeypadTarget("输入拉伸厚度 (mm)", 60.0, doc.unitSystem) { depth ->
                    extrudeActiveSketch(depthMm = depth, symmetric = false)
                }
            )
        }
    }

    fun closeKeypad() {
        _uiState.update { it.copy(keypadTarget = null) }
    }

    // ==================== 照片底图与双点标定 ====================

    fun loadUnderlayUri(uri: Uri) {
        val doc = _uiState.value.project ?: return
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }.getOrNull()
            }
            if (bmp != null) {
                _uiState.update {
                    it.copy(
                        underlayBitmap = bmp,
                        workspaceMode = WorkspaceMode.SKETCH_2D,
                        activeTool = SketchTool.CALIBRATE,
                        calibPtA = null,
                        calibPtB = null,
                        toastMessage = "已载入底图，请在画布点击已知长度两端（A → B）",
                    )
                }
                commitProject(doc.copy(underlay = doc.underlay.copy(imageUri = uri.toString(), visible = true)), "载入参考底图")
            } else {
                showToast("无法解码所选图片")
            }
        }
    }

    fun setUnderlayOpacity(opacity: Float) {
        val doc = _uiState.value.project ?: return
        commitProject(doc.copy(underlay = doc.underlay.copy(opacity = opacity)), "调节底图透明度", coalesceKey = "underlay_alpha")
    }

    private fun applyUnderlayCalibration(pa: Vec2, pb: Vec2, worldDist: Double, realMm: Double) {
        val doc = _uiState.value.project ?: return
        val factor = (realMm / worldDist).coerceIn(0.01, 500.0)
        commitProject(
            doc.copy(
                underlay = doc.underlay.copy(
                    calibrated = true,
                    pointA = pa,
                    pointB = pb,
                    realDistanceMm = realMm,
                    mmPerPixel = factor,
                )
            ),
            "底图双点比例尺标定",
        )
        _uiState.update {
            it.copy(
                activeTool = SketchTool.LINE,
                toastMessage = "标定完成：A-B 实际距离 ${doc.unitSystem.format(realMm)}",
            )
        }
    }

    // ==================== 导出与 STL 流形校验 ====================

    fun openExportSheet() {
        _uiState.update { it.copy(showExportSheet = true, pendingManifoldReport = null) }
    }

    fun closeExportSheet() {
        _uiState.update { it.copy(showExportSheet = false, pendingManifoldReport = null) }
    }

    fun runStlManifoldCheck() {
        val meshes = _uiState.value.rebuild?.renderMeshes.orEmpty()
        val report = MeshKernel.checkManifold(meshes)
        _uiState.update { it.copy(pendingManifoldReport = report) }
    }

    fun writeExportToUri(context: Context, uri: Uri, format: ExportFormat) {
        val state = _uiState.value
        val doc = state.project ?: return
        val meshes = state.rebuild?.renderMeshes.orEmpty()
        val bom = state.rebuild?.bomEntries.orEmpty()
        val activeSketch = state.rebuild?.solvedSketches?.get(doc.activeSketchId) ?: doc.activeSketch()

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = when (format) {
                        ExportFormat.GSCAD -> CadExporters.exportGscadBytes(doc)
                        ExportFormat.DXF -> CadExporters.exportDxfBytes(doc, activeSketch)
                        ExportFormat.PDF -> CadExporters.exportPdfBytes(doc, meshes, bom)
                        ExportFormat.GLB -> CadExporters.exportGlbBytes(doc, meshes)
                        ExportFormat.STL -> CadExporters.exportStlBytes(doc, meshes)
                        ExportFormat.PNG -> CadExporters.exportAnnotatedPngBytes(doc, meshes, state.camera.activePresetLabel)
                    }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入目标文件")
                    bytes.size
                }
            }
            result.fold(
                onSuccess = { size ->
                    val kb = "%.1f KB".format(size / 1024.0)
                    _uiState.update {
                        it.copy(
                            showExportSheet = false,
                            pendingManifoldReport = null,
                            toastMessage = "已导出 ${format.titleZh}（$kb，单位 ${doc.unitSystem.symbol}）",
                        )
                    }
                },
                onFailure = { err ->
                    showToast("导出失败: ${err.message}")
                }
            )
        }
    }

    private fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }
}
