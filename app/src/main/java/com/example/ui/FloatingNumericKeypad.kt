package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.kernel.UnitSystem
import com.example.ui.theme.NumericTextStyle

/**
 * 高频工程数值输入浮动键盘：支持 mm / cm / m 实时换算与增量步进微调（±1 / ±10）
 */
@Composable
fun FloatingNumericKeypad(
    target: KeypadTarget,
    onDismiss: () -> Unit,
) {
    var activeUnit by remember(target) { mutableStateOf(target.unit) }
    var inputText by remember(target) {
        mutableStateOf(activeUnit.format(target.initialMm, includeUnit = false))
    }

    fun currentMm(): Double = activeUnit.toMm(inputText.toDoubleOrNull() ?: 0.0)

    fun switchUnit(next: UnitSystem) {
        if (next == activeUnit) return
        val mm = currentMm()
        activeUnit = next
        inputText = next.format(mm, includeUnit = false)
    }

    fun nudge(deltaMm: Double) {
        val nextMm = (currentMm() + deltaMm).coerceAtLeast(0.0)
        inputText = activeUnit.format(nextMm, includeUnit = false)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 8.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(target.titleZh, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("keypad_close")) {
                        Icon(Icons.Default.Close, contentDescription = "关闭键盘")
                    }
                }

                // 数值显示区
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = inputText.ifEmpty { "0" },
                            style = NumericTextStyle.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = activeUnit.symbol,
                            style = NumericTextStyle.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // 单位换算芯片 + 等值提示
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UnitSystem.entries.forEach { u ->
                        FilterChip(
                            selected = activeUnit == u,
                            onClick = { switchUnit(u) },
                            label = { Text(u.symbol, style = NumericTextStyle) },
                            modifier = Modifier.testTag("keypad_unit_${u.symbol}"),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "=${UnitSystem.MM.format(currentMm())}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 增量微调快捷行
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(-10.0 to "-10", -1.0 to "-1", 1.0 to "+1", 10.0 to "+10").forEach { (d, lbl) ->
                        Surface(
                            onClick = { nudge(d) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("keypad_nudge_$lbl"),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("$lbl mm", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // 数字键盘网格
                val keys = listOf(
                    listOf("7", "8", "9"),
                    listOf("4", "5", "6"),
                    listOf("1", "2", "3"),
                    listOf(".", "0", "DEL"),
                )
                keys.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { key ->
                            Surface(
                                onClick = {
                                    when (key) {
                                        "DEL" -> if (inputText.isNotEmpty()) inputText = inputText.dropLast(1)
                                        "." -> if (!inputText.contains(".")) inputText = if (inputText.isEmpty()) "0." else "$inputText."
                                        else -> inputText = if (inputText == "0") key else inputText + key
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (key == "DEL") MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f).height(50.dp).testTag("keypad_key_$key"),
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (key == "DEL") {
                                        Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "退格")
                                    } else {
                                        Text(key, style = NumericTextStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        onClick = { inputText = "" },
                        modifier = Modifier.height(48.dp).testTag("keypad_clear"),
                    ) { Text("清空") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            val mm = currentMm()
                            if (mm > 0.0) {
                                target.onConfirmMm(mm)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.height(48.dp).testTag("keypad_confirm"),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Text("  确认 (${activeUnit.symbol})")
                    }
                }
            }
        }
    }
}
