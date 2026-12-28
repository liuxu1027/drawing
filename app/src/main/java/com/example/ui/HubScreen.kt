package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ProjectEntity
import com.example.kernel.CadTemplateId
import com.example.ui.theme.LocalCadColors
import com.example.ui.theme.NumericTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HubScreen(
    state: CadUiState,
    projects: List<ProjectEntity>,
    onOpenTemplate: (CadTemplateId) -> Unit,
    onOpenProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onAcceptRecovery: () -> Unit,
    onDismissRecovery: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    val cadColors = LocalCadColors.current
    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_hero_cad_1798459634964) else null

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 820.dp).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 顶部品牌栏
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Architecture,
                                        contentDescription = "矩构CAD",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            Column {
                                Text("矩构CAD", style = MaterialTheme.typography.headlineSmall)
                                Text(
                                    "2D/3D 参数化工程结构与空间制图",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = onToggleTheme, modifier = Modifier.testTag("hub_theme_toggle")) {
                            Icon(
                                if (state.darkBlueprint) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "切换蓝图/深色风格",
                            )
                        }
                    }
                }

                // WAL 崩溃恢复提示条
                state.recoveryBanner?.let { (label, doc) ->
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Default.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Column(Modifier.weight(1f)) {
                                    Text("检测到未提交的操作日志 (WAL)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "工程「${doc.name}」· $label",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                                TextButton(onClick = onDismissRecovery) { Text("忽略") }
                                Button(
                                    onClick = onAcceptRecovery,
                                    modifier = Modifier.testTag("wal_recover_button"),
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" 恢复")
                                }
                            }
                        }
                    }
                }

                // Hero 工程视觉横幅
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 7.5f)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onOpenTemplate(CadTemplateId.PORTAL_DEMO) }
                            .testTag("hub_hero_card"),
                    ) {
                        AsyncImage(
                            model = R.drawable.img_hero_cad_1798459634964,
                            contentDescription = "钢结构工程框架视图",
                            placeholder = previewPainter,
                            error = previewPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0xE60B1219), Color(0x880B1219), Color(0x220B1219))
                                    )
                                ),
                        )
                        Column(
                            modifier = Modifier.align(Alignment.CenterStart).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0x3338BDF8),
                                border = BorderStroke(1.dp, Color(0xAA38BDF8)),
                            ) {
                                Text(
                                    "MM 内核 · DAG 特征树 · 拓扑命名",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFBFE9FF),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            Text(
                                "尺寸精准 · 闭合可成体",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                            )
                            Text(
                                "点击新建空白工程或直接体验钢构底板支架",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                            )
                            Spacer(Modifier.height(2.dp))
                            Button(
                                onClick = { onOpenTemplate(CadTemplateId.BLANK) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF042031)),
                                modifier = Modifier.testTag("hub_new_blank_button"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(" 新建 2D/3D 工程", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // 结构模板库（矩形方管、圆管材、角钢支架等）
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("结构与管材模板库", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "预设基准单位 mm",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(CadTemplateId.entries) { tpl ->
                                TemplateCard(
                                    template = tpl,
                                    onClick = { onOpenTemplate(tpl) },
                                )
                            }
                        }
                    }
                }

                // 最近工程存档
                item {
                    Text("本地工程包 (${projects.size})", style = MaterialTheme.typography.titleMedium)
                }

                if (projects.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
                                Text("暂无本地工程", style = MaterialTheme.typography.titleSmall)
                                Text("可从上方结构模板库快速创建", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(projects, key = { it.projectId }) { proj ->
                        SavedProjectCard(
                            project = proj,
                            isDark = cadColors.isDark,
                            onOpen = { onOpenProject(proj.projectId) },
                            onDelete = { onDeleteProject(proj.projectId) },
                        )
                    }
                }

                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun TemplateCard(
    template: CadTemplateId,
    onClick: () -> Unit,
) {
    val cadColors = LocalCadColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.width(164.dp).testTag("template_${template.name.lowercase()}"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(cadColors.canvasBackground),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(48.dp)) {
                    val stroke = cadColors.entityPreview
                    val accent = cadColors.entitySelected
                    when (template) {
                        CadTemplateId.RECT_TUBE -> {
                            drawRect(stroke, Offset(6f, 12f), Size(size.width - 12f, size.height - 24f), style = Stroke(3.5f))
                            drawRect(stroke, Offset(14f, 20f), Size(size.width - 28f, size.height - 40f), style = Stroke(2.2f))
                        }
                        CadTemplateId.ROUND_PIPE -> {
                            drawCircle(stroke, size.minDimension * 0.42f, style = Stroke(3.5f))
                            drawCircle(accent, size.minDimension * 0.28f, style = Stroke(2.2f))
                        }
                        CadTemplateId.L_BRACKET -> {
                            drawLine(stroke, Offset(10f, 8f), Offset(10f, size.height - 10f), 4f)
                            drawLine(stroke, Offset(10f, size.height - 10f), Offset(size.width - 8f, size.height - 10f), 4f)
                            drawCircle(accent, 4f, Offset(size.width * 0.65f, size.height - 10f))
                        }
                        CadTemplateId.PORTAL_DEMO -> {
                            drawRect(stroke, Offset(4f, 26f), Size(size.width - 8f, 14f), style = Stroke(2.8f))
                            drawRect(accent, Offset(16f, 8f), Size(size.width - 32f, 18f), style = Stroke(2.4f))
                        }
                        CadTemplateId.BLANK -> {
                            drawLine(cadColors.gridMajor, Offset(size.width * 0.5f, 4f), Offset(size.width * 0.5f, size.height - 4f), 2f)
                            drawLine(cadColors.gridMajor, Offset(4f, size.height * 0.5f), Offset(size.width - 4f, size.height * 0.5f), 2f)
                            drawCircle(accent, 4.5f)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(template.titleZh, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(template.subtitleZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    template.specBadge,
                    style = NumericTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SavedProjectCard(
    project: ProjectEntity,
    isDark: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val timeText = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(project.updatedAtMs))
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("project_card_${project.projectId}"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (isDark) Color(0xFF1A2838) else Color(0xFFE0ECF7),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ViewInAr, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    project.description.ifBlank { "参数化 2D/3D 工程" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("草图 ${project.sketchCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text("特征 ${project.featureCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    Text("单位 ${project.unitSymbol}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_project_${project.projectId}")) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "删除工程", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
