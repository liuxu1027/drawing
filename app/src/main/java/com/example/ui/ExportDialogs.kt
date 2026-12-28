package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.export.CadExporters
import com.example.export.ExportFormat
import com.example.kernel.ManifoldReport
import com.example.kernel.ProjectDocument
import com.example.ui.theme.NumericTextStyle

/**
 * 多格式工程导出对话框（显式携带单位与比例文件名 + STL 流形预检）
 */
@Composable
fun ExportSheetDialog(
    project: ProjectDocument,
    manifoldReport: ManifoldReport?,
    onRequestStlCheck: () -> Unit,
    onExportFormat: (ExportFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("工程导出与交付", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "内核基准: mm · 当前显示: ${project.unitSystem.labelZh}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("export_close")) {
                        Icon(Icons.Default.Close, contentDescription = "关闭导出面板")
                    }
                }

                // STL 流形/水密校验报告卡片
                if (manifoldReport != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (manifoldReport.isWatertight) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.secondaryContainer,
                        border = BorderStroke(
                            1.dp,
                            if (manifoldReport.isWatertight) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.secondary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    if (manifoldReport.isWatertight) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                    contentDescription = null,
                                    tint = if (manifoldReport.isWatertight) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                                )
                                Text("STL 流形与三角面体检报告", style = MaterialTheme.typography.titleSmall)
                            }
                            Text(manifoldReport.summaryZh, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("三角面: ${manifoldReport.totalTriangles}", style = NumericTextStyle)
                                Text("边界边: ${manifoldReport.boundaryEdges}", style = NumericTextStyle)
                                Text("退化面: ${manifoldReport.degenerateTriangles}", style = NumericTextStyle)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Button(
                                    onClick = { onExportFormat(ExportFormat.STL) },
                                    modifier = Modifier.testTag("stl_confirm_export"),
                                ) {
                                    Icon(Icons.Default.FileDownload, contentDescription = null)
                                    Text(" 仍导出 STL")
                                }
                            }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(ExportFormat.entries) { fmt ->
                        val fileName = CadExporters.buildFileName(project, fmt)
                        Surface(
                            onClick = {
                                if (fmt == ExportFormat.STL && manifoldReport == null) onRequestStlCheck()
                                else onExportFormat(fmt)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().testTag("export_fmt_${fmt.ext}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        fmt.ext.uppercase(),
                                        style = NumericTextStyle,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(fmt.titleZh, style = MaterialTheme.typography.titleSmall)
                                        Text(fmt.categoryZh, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                    }
                                    Text(fmt.descZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(fileName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (fmt == ExportFormat.STL) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = "先校验流形", tint = MaterialTheme.colorScheme.tertiary)
                                } else {
                                    Icon(Icons.Default.FileDownload, contentDescription = "导出", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("返回画布") }
            }
        }
    }
}
