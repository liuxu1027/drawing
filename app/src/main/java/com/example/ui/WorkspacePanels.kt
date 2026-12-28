package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernel.BooleanOp
import com.example.kernel.ConstraintKind
import com.example.kernel.CutShape
import com.example.kernel.DefaultMaterials
import com.example.kernel.FeatureParams
import com.example.kernel.FeatureStatus
import com.example.kernel.SectionAxis
import com.example.kernel.SolverStatus
import com.example.ui.theme.NumericTextStyle

@Composable
fun InspectorPanel(
    state: CadUiState,
    viewModel: CadViewModel,
    onPickUnderlayPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val project = state.project ?: return
    val rebuild = state.rebuild

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TabRow(
                selectedTabIndex = state.inspectorTab.ordinal,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                InspectorTab.entries.forEach { tab ->
                    Tab(
                        selected = state.inspectorTab == tab,
                        onClick = { viewModel.setInspectorTab(tab) },
                        text = { Text(tab.labelZh, style = MaterialTheme.typography.titleSmall, maxLines = 1) },
                        modifier = Modifier.testTag("tab_${tab.name.lowercase()}"),
                    )
                }
            }

            Column(modifier = Modifier.padding(12.dp)) {
                when (state.inspectorTab) {
                    InspectorTab.MODEL -> ModelTabContent(state, viewModel, onPickUnderlayPhoto)
                    InspectorTab.CONSTRAINTS -> ConstraintsTabContent(state, viewModel)
                    InspectorTab.TREE -> FeatureTreeTabContent(state, viewModel)
                    InspectorTab.BOM -> BomTabContent(state, viewModel)
                }
            }
        }
    }
}

@Composable
private fun ModelTabContent(
    state: CadUiState,
    viewModel: CadViewModel,
    onPickUnderlayPhoto: () -> Unit,
) {
    val project = state.project ?: return
    val sk = project.activeSketch()
    val cache = sk?.let { state.rebuild?.sketchCaches?.get(it.id) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 闭合状态速览
        val loopCount = cache?.closedLoops?.size ?: 0
        val gapCount = cache?.openGaps?.size ?: 0
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (gapCount > 0) MaterialTheme.colorScheme.errorContainer.copy(0.45f)
            else MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, if (gapCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (loopCount > 0) "闭合轮廓 $loopCount 个 · 可拉伸成体" else if (gapCount > 0) "发现 $gapCount 处断口" else "当前草图无闭合环",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (gapCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    "面数 ${state.rebuild?.totalTriangles ?: 0}",
                    style = NumericTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 2D -> 3D 建模操作行
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Button(
                onClick = { viewModel.openExtrudeKeypad() },
                modifier = Modifier.height(48.dp).testTag("action_extrude"),
            ) {
                Icon(Icons.Default.AddBox, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(" 拉伸")
            }
            OutlinedButton(
                onClick = { viewModel.extrudeActiveSketch(depthMm = 120.0, symmetric = true, wallThicknessMm = 4.0) },
                modifier = Modifier.height(48.dp).testTag("action_extrude_tube"),
            ) { Text("管材壁厚4") }
            OutlinedButton(
                onClick = { viewModel.addCutHoleFeature(CutShape.CIRCLE, 9.0) },
                modifier = Modifier.height(48.dp).testTag("action_cut_hole"),
            ) { Text("开圆孔") }
            OutlinedButton(
                onClick = { viewModel.addBevelFeature(isFillet = true, radiusMm = 3.0) },
                modifier = Modifier.height(48.dp).testTag("action_fillet"),
            ) { Text("圆角R3") }
            OutlinedButton(
                onClick = { viewModel.addBevelFeature(isFillet = false, radiusMm = 3.0) },
                modifier = Modifier.height(48.dp).testTag("action_chamfer"),
            ) { Text("倒角C3") }
            OutlinedButton(
                onClick = { viewModel.revolveActiveSketch(360.0) },
                modifier = Modifier.height(48.dp).testTag("action_revolve"),
            ) { Text("旋转") }
            OutlinedButton(
                onClick = { viewModel.newSketchOnTopFace() },
                modifier = Modifier.height(48.dp).testTag("action_face_sketch"),
            ) {
                Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(" 顶面草图")
            }
            OutlinedButton(
                onClick = { viewModel.addBooleanFeature(BooleanOp.UNION) },
                modifier = Modifier.height(48.dp).testTag("action_bool_union"),
            ) { Text("布尔并") }
            OutlinedButton(
                onClick = { viewModel.addBooleanFeature(BooleanOp.SUBTRACT) },
                modifier = Modifier.height(48.dp).testTag("action_bool_sub"),
            ) { Text("布尔差") }
        }

        // 单平面剖切控制
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("剖切", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SectionAxis.entries.forEach { axis ->
                FilterChip(
                    selected = state.sectionAxis == axis,
                    onClick = { viewModel.setSectionAxis(axis) },
                    label = { Text(axis.labelZh, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("section_${axis.name.lowercase()}"),
                )
            }
        }
        if (state.sectionAxis != SectionAxis.NONE) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    project.unitSystem.format(state.sectionPosMm.toDouble()),
                    style = NumericTextStyle,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Slider(
                    value = state.sectionPosMm,
                    onValueChange = { viewModel.setSectionPos(it) },
                    valueRange = -120f..160f,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 照片底图双点标定入口
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onPickUnderlayPhoto,
                modifier = Modifier.height(48.dp).testTag("pick_underlay_button"),
            ) {
                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(if (project.underlay.imageUri == null) " 载入照片底图" else " 更换底图")
            }
            if (project.underlay.imageUri != null) {
                Text(
                    if (project.underlay.calibrated) "已标定 ${project.unitSystem.format(project.underlay.realDistanceMm)}"
                    else "待双点标定",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (project.underlay.calibrated) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                )
                Slider(
                    value = project.underlay.opacity,
                    onValueChange = { viewModel.setUnderlayOpacity(it) },
                    valueRange = 0.1f..0.9f,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ConstraintsTabContent(state: CadUiState, viewModel: CadViewModel) {
    val project = state.project ?: return
    val sk = project.activeSketch() ?: return
    val cache = state.rebuild?.sketchCaches?.get(sk.id)
    val status = cache?.status ?: SolverStatus.UNDER_CONSTRAINED

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "求解状态：${status.labelZh}（DOF ${cache?.dofEstimate ?: 0}）",
                style = MaterialTheme.typography.titleSmall,
                color = when (status) {
                    SolverStatus.SOLVED -> MaterialTheme.colorScheme.tertiary
                    SolverStatus.CONFLICTED -> MaterialTheme.colorScheme.error
                    SolverStatus.UNDER_CONSTRAINED -> MaterialTheme.colorScheme.secondary
                },
            )
            Text(
                "迭代 ${cache?.iterationsUsed ?: 0}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 添加约束快捷按钮
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                ConstraintKind.HORIZONTAL,
                ConstraintKind.VERTICAL,
                ConstraintKind.DISTANCE,
                ConstraintKind.RADIUS,
            ).forEach { kind ->
                OutlinedButton(
                    onClick = { viewModel.applyConstraintToSelected(kind) },
                    modifier = Modifier.height(48.dp).testTag("add_cs_${kind.name.lowercase()}"),
                ) { Text("${kind.badge} ${kind.labelZh}") }
            }
        }

        // 断口一键闭合
        cache?.openGaps.orEmpty().forEach { gap ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(0.4f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "断口间隙 ${project.unitSystem.format(gap.distanceMm)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { viewModel.closeOpenGap(gap.pointAId, gap.pointBId) }) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" 重合闭合")
                    }
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().height(120.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(sk.constraints, key = { it.id }) { cs ->
                val conflicted = cs.id in cache?.conflictedConstraintIds.orEmpty()
                Surface(
                    onClick = { if (cs.value != null) viewModel.openConstraintKeypad(cs) },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(
                        1.dp,
                        if (conflicted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                cs.kind.badge,
                                style = NumericTextStyle,
                                color = if (conflicted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                if (conflicted) "${cs.kind.labelZh} (冲突)" else cs.kind.labelZh,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (conflicted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                            cs.value?.let { v ->
                                Text(
                                    if (cs.kind == ConstraintKind.ANGLE) "${"%.1f".format(v)}°" else project.unitSystem.format(v),
                                    style = NumericTextStyle,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                        IconButton(onClick = { viewModel.deleteConstraint(cs.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "删除约束", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureTreeTabContent(state: CadUiState, viewModel: CadViewModel) {
    val project = state.project ?: return
    val features = project.features
    val cutoff = project.effectiveRollbackIndex()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 历史回退游标 Rollback Bar
        if (features.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "回退游标 ${cutoff + 1}/${features.size}",
                    style = NumericTextStyle,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Slider(
                    value = cutoff.toFloat(),
                    onValueChange = { viewModel.setRollbackIndex(it.toInt()) },
                    valueRange = 0f..features.lastIndex.toFloat(),
                    steps = (features.size - 2).coerceAtLeast(0),
                    modifier = Modifier.weight(1f).testTag("rollback_bar_slider"),
                )
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().height(155.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(features, key = { _, f -> f.id }) { idx, node ->
                val eval = state.rebuild?.featureStates?.get(node.id)
                val rolledBack = idx > cutoff
                val statusIcon = when {
                    rolledBack -> Icons.Default.VisibilityOff
                    eval?.status == FeatureStatus.BROKEN_REF || eval?.status == FeatureStatus.FAILED -> Icons.Default.ErrorOutline
                    node.suppressed -> Icons.Default.WarningAmber
                    else -> Icons.Default.CheckCircle
                }
                val statusTint = when {
                    rolledBack || node.suppressed -> MaterialTheme.colorScheme.onSurfaceVariant
                    eval?.status == FeatureStatus.BROKEN_REF || eval?.status == FeatureStatus.FAILED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.tertiary
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (rolledBack) MaterialTheme.colorScheme.background.copy(0.45f) else MaterialTheme.colorScheme.background,
                    border = BorderStroke(
                        1.dp,
                        if (eval?.status == FeatureStatus.BROKEN_REF || eval?.status == FeatureStatus.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("tree_node_${node.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(statusIcon, contentDescription = eval?.status?.labelZh, tint = statusTint, modifier = Modifier.size(18.dp))
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                "${idx + 1}. ${node.name}",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                eval?.message ?: node.kind.labelZh,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (node.params is FeatureParams.ExtrudeParams) {
                            IconButton(onClick = { viewModel.updateFeatureDepth(node.id) }) {
                                Icon(Icons.Default.Edit, contentDescription = "修改拉伸参数", modifier = Modifier.size(18.dp))
                            }
                        } else if (node.params is FeatureParams.SketchParams) {
                            TextButton(onClick = { viewModel.activateSketch(node.params.sketchId) }) {
                                Text("编辑", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        IconButton(onClick = { viewModel.isolateFeature(node.id) }) {
                            Icon(
                                Icons.Default.FilterCenterFocus,
                                contentDescription = "隔离构件",
                                tint = if (state.isolatedFeatureId == node.id) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { viewModel.toggleFeatureVisible(node.id) }) {
                            Icon(
                                if (node.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = "显示或隐藏",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { viewModel.toggleFeatureSuppressed(node.id) }) {
                            Icon(
                                Icons.Default.WarningAmber,
                                contentDescription = "抑制特征",
                                tint = if (node.suppressed) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BomTabContent(state: CadUiState, viewModel: CadViewModel) {
    val entries = state.rebuild?.bomEntries.orEmpty()
    val totalWeight = entries.sumOf { it.weightKg }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("材料清单 BOM (${entries.size} 项)", style = MaterialTheme.typography.titleSmall)
            Text(
                "总重 ${"%.2f".format(totalWeight)} kg",
                style = NumericTextStyle,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(modifier = Modifier.fillMaxWidth().height(155.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries, key = { it.featureId }) { item ->
                var editingNote by remember(item.featureId, item.note) { mutableStateOf(item.note) }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(item.partName, style = MaterialTheme.typography.titleSmall)
                            Text("${"%.2f".format(item.weightKg)} kg", style = NumericTextStyle, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            "${item.bboxDesc}  ·  ${"%.1f".format(item.volumeCm3)} cm³",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DefaultMaterials.forEach { mat ->
                                FilterChip(
                                    selected = item.materialName == mat.name,
                                    onClick = { viewModel.updateFeatureMaterial(item.featureId, mat.id) },
                                    label = { Text(mat.name, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = editingNote,
                            onValueChange = {
                                editingNote = it
                                viewModel.updateFeatureNote(item.featureId, it)
                            },
                            label = { Text("构件备注") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
