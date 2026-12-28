package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Hexagon
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.export.CadExporters
import com.example.export.ExportFormat
import com.example.kernel.SketchOps
import com.example.kernel.SketchSolveCache
import com.example.kernel.SnapKind
import com.example.kernel.SnapResult
import com.example.kernel.SolverStatus
import com.example.kernel.UnitSystem
import com.example.kernel.Vec2
import com.example.render.CameraPreset
import com.example.render.Canvas2DRenderer
import com.example.render.Canvas3DRenderer
import com.example.render.SketchRenderOverlay
import com.example.ui.theme.LocalCadColors
import com.example.ui.theme.NumericTextStyle
import kotlin.math.hypot

@Composable
fun WorkspaceScreen(
    state: CadUiState,
    viewModel: CadViewModel,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val project = state.project ?: return
    val cadColors = LocalCadColors.current

    BackHandler { viewModel.returnToHub() }

    // 零权限照片选择器（底图双点标定）
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) viewModel.loadUnderlayUri(uri)
    }

    // 系统 SAF 免权限多格式导出
    var pendingExportFormat by remember { mutableStateOf<ExportFormat?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val fmt = pendingExportFormat
        if (uri != null && fmt != null) {
            viewModel.writeExportToUri(context, uri, fmt)
        }
        pendingExportFormat = null
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    var unitMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { viewModel.returnToHub() }, modifier = Modifier.testTag("ws_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回工作台")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            project.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val skCache = project.activeSketch()?.let { state.rebuild?.sketchCaches?.get(it.id) }
                        val statusColor = when (skCache?.status) {
                            SolverStatus.SOLVED -> MaterialTheme.colorScheme.tertiary
                            SolverStatus.CONFLICTED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.secondary
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(7.dp).background(statusColor, CircleShape)
                            )
                            Text(
                                "${skCache?.status?.labelZh ?: "就绪"} · ${state.lastSavedLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }

                    // 单位切换芯片
                    Box {
                        Surface(
                            onClick = { unitMenuExpanded = true },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.testTag("ws_unit_chip"),
                        ) {
                            Text(
                                project.unitSystem.symbol.uppercase(),
                                style = NumericTextStyle,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                        DropdownMenu(expanded = unitMenuExpanded, onDismissRequest = { unitMenuExpanded = false }) {
                            UnitSystem.entries.forEach { u ->
                                DropdownMenuItem(
                                    text = { Text(u.labelZh) },
                                    onClick = {
                                        viewModel.setUnitSystem(u)
                                        unitMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    IconButton(onClick = { viewModel.undo() }, enabled = state.canUndo, modifier = Modifier.testTag("ws_undo")) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "撤销")
                    }
                    IconButton(onClick = { viewModel.redo() }, enabled = state.canRedo, modifier = Modifier.testTag("ws_redo")) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "重做")
                    }
                    IconButton(onClick = { viewModel.saveNow() }, modifier = Modifier.testTag("ws_save")) {
                        Icon(Icons.Default.Save, contentDescription = "保存工程")
                    }
                    IconButton(onClick = { viewModel.openExportSheet() }, modifier = Modifier.testTag("ws_export")) {
                        Icon(Icons.Default.FileUpload, contentDescription = "导出图纸/模型", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(innerPadding)
        ) {
            val isWide = maxWidth >= 700.dp

            val canvasBlock: @Composable (Modifier) -> Unit = { mod ->
                Box(modifier = mod) {
                    InteractiveCadCanvas(
                        state = state,
                        viewModel = viewModel,
                        onSnapHit = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                    )

                    // 顶部浮层：2D/3D 模式切换 + 投影切换 + LOD 告警 + 主题切换
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp, start = 8.dp, end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = cadColors.panelGlass,
                            border = BorderStroke(1.dp, cadColors.panelBorder),
                        ) {
                            Row(modifier = Modifier.padding(3.dp)) {
                                WorkspaceMode.entries.forEach { m ->
                                    val selected = state.workspaceMode == m
                                    Surface(
                                        onClick = { viewModel.setWorkspaceMode(m) },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                        modifier = Modifier.testTag("mode_${m.name.lowercase()}"),
                                    ) {
                                        Text(
                                            m.labelZh,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (state.workspaceMode == WorkspaceMode.MODEL_3D) {
                            Surface(
                                onClick = { viewModel.toggleProjection() },
                                shape = RoundedCornerShape(16.dp),
                                color = cadColors.panelGlass,
                                border = BorderStroke(1.dp, cadColors.panelBorder),
                                modifier = Modifier.testTag("toggle_projection"),
                            ) {
                                Text(
                                    if (state.camera.orthographic) "正交" else "透视",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        } else {
                            Surface(
                                onClick = { viewModel.toggleGridSnap() },
                                shape = RoundedCornerShape(16.dp),
                                color = cadColors.panelGlass,
                                border = BorderStroke(1.dp, if (state.enableGridSnap) MaterialTheme.colorScheme.primary else cadColors.panelBorder),
                                modifier = Modifier.testTag("toggle_grid_snap"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Default.GridOn, contentDescription = "网格捕捉", modifier = Modifier.size(14.dp), tint = if (state.enableGridSnap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("吸附", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Surface(
                            onClick = { viewModel.toggleTheme() },
                            shape = CircleShape,
                            color = cadColors.panelGlass,
                            border = BorderStroke(1.dp, cadColors.panelBorder),
                            modifier = Modifier.testTag("ws_theme_toggle"),
                        ) {
                            Icon(
                                if (state.darkBlueprint) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "切换蓝图/深色主题",
                                modifier = Modifier.padding(7.dp).size(16.dp),
                            )
                        }
                    }

                    // LOD 面数告警胶囊
                    if (state.lodWarning) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 10.dp),
                        ) {
                            Text(
                                "高面数 LOD 提醒",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    // 移动端底部折叠手柄
                    if (!isWide) {
                        Surface(
                            onClick = { viewModel.toggleInspectorExpanded() },
                            shape = RoundedCornerShape(20.dp),
                            color = cadColors.panelGlass,
                            border = BorderStroke(1.dp, cadColors.panelBorder),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).testTag("toggle_inspector"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    if (state.inspectorExpanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                    contentDescription = "展开/收起属性栏",
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(if (state.inspectorExpanded) "收起" else "属性", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            if (isWide) {
                // 平板/横屏：左侧工具栏 + 中央画布 + 右侧常驻检查器
                Row(modifier = Modifier.fillMaxSize()) {
                    LeftToolRail(state = state, viewModel = viewModel)
                    canvasBlock(Modifier.weight(1f).fillMaxHeight())
                    InspectorPanel(
                        state = state,
                        viewModel = viewModel,
                        onPickUnderlayPhoto = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.width(340.dp).fillMaxHeight(),
                    )
                }
            } else {
                // 手机竖屏防误触布局：左侧工具与视图快捷键 + 中央画布 + 底部属性与特征树面板
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LeftToolRail(state = state, viewModel = viewModel)
                        canvasBlock(Modifier.weight(1f).fillMaxHeight())
                    }
                    AnimatedVisibility(visible = state.inspectorExpanded) {
                        InspectorPanel(
                            state = state,
                            viewModel = viewModel,
                            onPickUnderlayPhoto = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    // 浮动工程数字键盘（高频数值输入 + 单位换算）
    state.keypadTarget?.let { target ->
        FloatingNumericKeypad(target = target, onDismiss = { viewModel.closeKeypad() })
    }

    // 多格式导出弹窗（含 STL 流形预检）
    if (state.showExportSheet) {
        ExportSheetDialog(
            project = project,
            manifoldReport = state.pendingManifoldReport,
            onRequestStlCheck = { viewModel.runStlManifoldCheck() },
            onExportFormat = { fmt ->
                pendingExportFormat = fmt
                exportLauncher.launch(CadExporters.buildFileName(project, fmt))
            },
            onDismiss = { viewModel.closeExportSheet() },
        )
    }
}

/**
 * 左侧防误触工具与视图快捷切换栏（所有控件保障 48.dp 最小触控热区）
 */
@Composable
private fun LeftToolRail(
    state: CadUiState,
    viewModel: CadViewModel,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.width(56.dp).fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (state.workspaceMode == WorkspaceMode.SKETCH_2D) {
                val tools: List<Triple<SketchTool, ImageVector, String>> = listOf(
                    Triple(SketchTool.SELECT, Icons.Default.NearMe, "选择"),
                    Triple(SketchTool.LINE, Icons.Default.ShowChart, "直线"),
                    Triple(SketchTool.RECT, Icons.Default.CropSquare, "矩形"),
                    Triple(SketchTool.CIRCLE, Icons.Default.Circle, "圆"),
                    Triple(SketchTool.POLYGON, Icons.Default.Hexagon, "六边形"),
                    Triple(SketchTool.OFFSET, Icons.Default.OpenInFull, "偏移"),
                    Triple(SketchTool.TRIM, Icons.Default.ContentCut, "修剪"),
                    Triple(SketchTool.EXTEND, Icons.Default.LinearScale, "延伸"),
                    Triple(SketchTool.CALIBRATE, Icons.Default.Straighten, "标定"),
                )
                tools.forEach { (tool, icon, label) ->
                    val active = state.activeTool == tool
                    IconButton(
                        onClick = { viewModel.setSketchTool(tool) },
                        modifier = Modifier
                            .background(
                                if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .testTag("tool_${tool.name.lowercase()}"),
                    ) {
                        Icon(
                            icon,
                            contentDescription = label,
                            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            } else {
                Icon(
                    Icons.Default.ViewInAr,
                    contentDescription = "视图切换",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp).size(22.dp),
                )
            }

            HorizontalDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))

            // 顶 / 前 / 侧 / 等轴测 快捷视图切换
            CameraPreset.entries.forEach { preset ->
                val isCurrent = state.workspaceMode == WorkspaceMode.MODEL_3D && state.camera.activePresetLabel == preset.labelZh
                Surface(
                    onClick = { viewModel.setCameraPreset(preset) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier.size(48.dp).testTag("view_${preset.name.lowercase()}"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            preset.shortZh,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractiveCadCanvas(
    state: CadUiState,
    viewModel: CadViewModel,
    onSnapHit: () -> Unit,
) {
    val project = state.project ?: return
    val cadColors = LocalCadColors.current
    val activeSketch = state.rebuild?.solvedSketches?.get(project.activeSketchId) ?: project.activeSketch()
    val sketchCache = activeSketch?.let { state.rebuild?.sketchCaches?.get(it.id) } ?: SketchSolveCache()

    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeSnap by remember { mutableStateOf<SnapResult?>(null) }
    var touchPos by remember { mutableStateOf<Offset?>(null) }
    var previewStart by remember { mutableStateOf<Vec2?>(null) }
    var previewEnd by remember { mutableStateOf<Vec2?>(null) }
    var lastSnapKind by remember { mutableStateOf(SnapKind.NONE) }

    fun toWorld2D(screen: Offset): Vec2 {
        val wx = (screen.x - canvasSize.width * 0.5f - state.sketchPan.x) / state.sketchScalePxPerMm
        val wy = -(screen.y - canvasSize.height * 0.5f - state.sketchPan.y) / state.sketchScalePxPerMm
        return Vec2(wx.toDouble(), wy.toDouble())
    }

    Box(modifier = Modifier.fillMaxSize().onSizeChanged { canvasSize = it }) {
        // 照片参考底图（2D 模式且已载入底图时叠加显示）
        if (state.workspaceMode == WorkspaceMode.SKETCH_2D && project.underlay.visible && state.underlayBitmap != null) {
            Image(
                bitmap = state.underlayBitmap.asImageBitmap(),
                contentDescription = "参考照片底图",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().alpha(project.underlay.opacity),
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("cad_viewport_canvas")
                .pointerInput(state.workspaceMode, state.activeTool, state.sketchScalePxPerMm, state.sketchPan, activeSketch, state.enableGridSnap, state.enableOrthoSnap) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val startScreen = firstDown.position
                        var moved = false
                        var multiTouch = false

                        if (state.workspaceMode == WorkspaceMode.SKETCH_2D && activeSketch != null &&
                            state.activeTool in listOf(SketchTool.LINE, SketchTool.RECT, SketchTool.CIRCLE, SketchTool.POLYGON)
                        ) {
                            val rawStart = toWorld2D(startScreen)
                            val snapStart = SketchOps.findSnap(
                                rawStart, activeSketch, project.gridSpacingMm,
                                snapRadiusMm = (16f / state.sketchScalePxPerMm).toDouble(),
                                enableGrid = state.enableGridSnap, enableOrtho = state.enableOrthoSnap,
                            )
                            previewStart = snapStart.point
                            previewEnd = snapStart.point
                            activeSnap = snapStart
                            touchPos = startScreen
                        }

                        var prevSingle = startScreen
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                multiTouch = true
                                previewStart = null
                                previewEnd = null
                                touchPos = null
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (state.workspaceMode == WorkspaceMode.MODEL_3D) {
                                    viewModel.zoomAndPanCamera(zoom, pan)
                                } else {
                                    viewModel.zoomAndPanSketch(zoom, pan)
                                }
                                event.changes.forEach { it.consume() }
                            } else if (pressed.size == 1 && !multiTouch) {
                                val cur = pressed.first().position
                                val delta = cur - prevSingle
                                if (hypot(delta.x, delta.y) > 2f) moved = true
                                prevSingle = cur

                                if (state.workspaceMode == WorkspaceMode.MODEL_3D) {
                                    viewModel.orbitCamera(delta.x, delta.y)
                                    pressed.first().consume()
                                } else if (activeSketch != null) {
                                    when (state.activeTool) {
                                        SketchTool.LINE, SketchTool.RECT, SketchTool.CIRCLE, SketchTool.POLYGON -> {
                                            val raw = toWorld2D(cur)
                                            val snap = SketchOps.findSnap(
                                                raw, activeSketch, project.gridSpacingMm,
                                                snapRadiusMm = (16f / state.sketchScalePxPerMm).toDouble(),
                                                anchorWorld = previewStart,
                                                enableGrid = state.enableGridSnap,
                                                enableOrtho = state.enableOrthoSnap,
                                            )
                                            if (snap.kind != SnapKind.NONE && snap.kind != lastSnapKind) onSnapHit()
                                            lastSnapKind = snap.kind
                                            activeSnap = snap
                                            touchPos = cur
                                            previewEnd = snap.point
                                            pressed.first().consume()
                                        }
                                        else -> {
                                            if (moved) {
                                                viewModel.zoomAndPanSketch(1f, delta)
                                                pressed.first().consume()
                                            }
                                        }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        if (!multiTouch) {
                            if (state.workspaceMode == WorkspaceMode.SKETCH_2D && activeSketch != null) {
                                val p0 = previewStart
                                val p1 = previewEnd
                                if (p0 != null && p1 != null && moved) {
                                    when (state.activeTool) {
                                        SketchTool.LINE -> viewModel.addLineSegment(p0, p1)
                                        SketchTool.RECT -> viewModel.addRectangle(p0, p1)
                                        SketchTool.CIRCLE -> viewModel.addCircle(p0, p0.distanceTo(p1))
                                        SketchTool.POLYGON -> viewModel.addPolygon(p0, p0.distanceTo(p1), 6)
                                        else -> Unit
                                    }
                                } else if (!moved) {
                                    val w = toWorld2D(startScreen)
                                    val tol = (18f / state.sketchScalePxPerMm).toDouble()
                                    viewModel.handleSketchTap(w, tol)
                                }
                            }
                        }
                        previewStart = null
                        previewEnd = null
                        touchPos = null
                        activeSnap = null
                    }
                }
        ) {
            if (state.workspaceMode == WorkspaceMode.SKETCH_2D && activeSketch != null) {
                val previewPts = if (previewStart != null && previewEnd != null) listOf(previewStart!!, previewEnd!!) else emptyList()
                val previewR = if ((state.activeTool == SketchTool.CIRCLE || state.activeTool == SketchTool.POLYGON) && previewPts.size == 2) {
                    previewPts[0].distanceTo(previewPts[1])
                } else null
                Canvas2DRenderer.draw2D(
                    scope = this,
                    sketch = activeSketch,
                    cache = sketchCache,
                    unitSystem = project.unitSystem,
                    gridSpacingMm = project.gridSpacingMm,
                    scalePxPerMm = state.sketchScalePxPerMm,
                    pan = state.sketchPan,
                    colors = cadColors,
                    overlay = SketchRenderOverlay(
                        selectedEntityId = state.selectedEntityId,
                        selectedConstraintId = state.selectedConstraintId,
                        activeSnap = activeSnap,
                        touchScreenPos = touchPos,
                        previewPoints = previewPts,
                        previewCircleRadiusMm = previewR,
                        calibrationPointA = state.calibPtA,
                        calibrationPointB = state.calibPtB,
                        showConstraints = state.showConstraints,
                        showDimensions = state.showDimensions,
                    ),
                    underlay = project.underlay,
                )
            } else {
                Canvas3DRenderer.draw3D(
                    scope = this,
                    meshes = state.rebuild?.renderMeshes.orEmpty(),
                    camera = state.camera,
                    colors = cadColors,
                    unitSystem = project.unitSystem,
                    sectionAxis = state.sectionAxis,
                    sectionPosMm = state.sectionPosMm.toDouble(),
                    selectedFaceTag = state.selectedFaceTag,
                )
            }
        }
    }
}
