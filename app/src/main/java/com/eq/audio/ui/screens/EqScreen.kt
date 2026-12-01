package com.eq.audio.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.eq.audio.AppViewModel
import com.eq.audio.data.BuiltInPresets
import com.eq.audio.ui.components.AppSection
import com.eq.audio.ui.components.formatGain
import kotlin.math.abs

private val FrequencyLabels = listOf(
    "20", "25", "31.5", "40", "50", "63", "80", "100", "125", "160", "200",
    "250", "315", "400", "500", "630", "800", "1k", "1.25k", "1.6k", "2k",
    "2.5k", "3.15k", "4k", "5k", "6.3k", "8k", "10k", "12.5k", "16k", "20k"
)

@Composable
fun EqScreen(
    vm: AppViewModel,
    onImportPresets: () -> Unit,
    onExportPresets: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings by vm.settings.collectAsState()
    val presets by vm.presets.collectAsState()
    val busy by vm.busy.collectAsState()
    var presetMenuExpanded by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    val allPresets = presets.ifEmpty { BuiltInPresets.all }
    val activePreset = allPresets.firstOrNull { it.id == settings.activePreset }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("31 段 EQ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "精确频率 · -6 至 +6 dB · 0.5 dB 步进",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            AppSection(title = "预设", subtitle = "内置预设与自定义预设共用同一套 31 段曲线") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { presetMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy
                        ) {
                            Text(
                                text = activePreset?.name ?: "选择预设",
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Start
                            )
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = "展开预设列表")
                        }
                        DropdownMenu(
                            expanded = presetMenuExpanded,
                            onDismissRequest = { presetMenuExpanded = false }
                        ) {
                            allPresets.forEach { preset ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(preset.name)
                                            Text(
                                                if (preset.builtIn) "内置" else "自定义",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        vm.applyPreset(preset)
                                        presetMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                presetName = ""
                                showSaveDialog = true
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !busy
                        ) {
                            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("保存")
                        }
                        OutlinedButton(
                            onClick = onImportPresets,
                            modifier = Modifier.weight(1f),
                            enabled = !busy
                        ) {
                            Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("导入")
                        }
                        OutlinedButton(
                            onClick = onExportPresets,
                            modifier = Modifier.weight(1f),
                            enabled = !busy
                        ) {
                            Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("导出")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("频段", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "左右滑动 · 双击归零",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(356.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(settings.gains) { index, gain ->
                    EqBand(
                        index = index,
                        frequency = FrequencyLabels.getOrElse(index) { "${index + 1}" },
                        gain = gain,
                        onGainChange = { vm.updateGain(index, it) }
                    )
                }
            }
        }

        item {
            Text(
                "提示：每段支持 0.5 dB 步进，拖动滑杆或使用 + / − 按钮调整。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("保存当前 EQ 预设") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it.take(60) },
                    label = { Text("预设名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.savePreset(presetName.trim())
                        showSaveDialog = false
                    },
                    enabled = presetName.isNotBlank() && !busy
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EqBand(
    index: Int,
    frequency: String,
    gain: Float,
    onGainChange: (Float) -> Unit
) {
    val active = abs(gain) >= 0.05f
    Surface(
        modifier = Modifier.width(84.dp),
        shape = RoundedCornerShape(18.dp),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
        },
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "${index + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (frequency.endsWith("k")) frequency else "$frequency Hz",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            VerticalEqSlider(
                value = gain,
                contentDescription = "第 ${index + 1} 段，$frequency 赫兹",
                onValueChange = onGainChange
            )
            Text(
                text = formatGain(gain),
                style = MaterialTheme.typography.labelSmall,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    onClick = { onGainChange((gain - 0.5f).coerceIn(-6f, 6f)) },
                    modifier = Modifier.width(34.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) { Text("−", style = MaterialTheme.typography.titleMedium) }
                TextButton(
                    onClick = { onGainChange((gain + 0.5f).coerceIn(-6f, 6f)) },
                    modifier = Modifier.width(34.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) { Text("+", style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

@Composable
private fun VerticalEqSlider(
    value: Float,
    contentDescription: String,
    onValueChange: (Float) -> Unit
) {
    fun valueAt(y: Float, height: Float): Float {
        if (height <= 0f) return value
        val normalized = (1f - (y / height)).coerceIn(0f, 1f)
        return (-6f + normalized * 12f).coerceIn(-6f, 6f)
    }

    val trackColor = MaterialTheme.colorScheme.outline
    val activeColor = MaterialTheme.colorScheme.primary
    val thumbColor = if (abs(value) >= 0.05f) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
    val zeroLineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    Canvas(
        modifier = Modifier
            .size(width = 46.dp, height = 188.dp)
            .semantics {
                this.contentDescription = contentDescription
                progressBarRangeInfo = ProgressBarRangeInfo(value, -6f..6f, 24)
                stateDescription = formatGain(value)
                setProgress { target ->
                    onValueChange(target.coerceIn(-6f, 6f))
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onValueChange(0f) })
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> onValueChange(valueAt(offset.y, size.height.toFloat())) },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        onValueChange(valueAt(change.position.y, size.height.toFloat()))
                    }
                )
            }
    ) {
        val centerX = size.width / 2f
        val zeroY = size.height / 2f
        val thumbY = size.height * (1f - ((value + 6f) / 12f))
        val strokeWidth = 6.dp.toPx()
        drawLine(
            color = trackColor,
            start = Offset(centerX, 0f),
            end = Offset(centerX, size.height),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = activeColor,
            start = Offset(centerX, zeroY),
            end = Offset(centerX, thumbY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = zeroLineColor,
            start = Offset(5.dp.toPx(), zeroY),
            end = Offset(size.width - 5.dp.toPx(), zeroY),
            strokeWidth = 1.dp.toPx()
        )
        for (tick in listOf(-6f, -3f, 0f, 3f, 6f)) {
            val y = size.height * (1f - ((tick + 6f) / 12f))
            drawLine(
                color = Color.White.copy(alpha = if (tick == 0f) 0.32f else 0.13f),
                start = Offset(centerX - 11.dp.toPx(), y),
                end = Offset(centerX + 11.dp.toPx(), y),
                strokeWidth = 1.dp.toPx()
            )
        }
        drawCircle(
            color = thumbColor,
            radius = 9.dp.toPx(),
            center = Offset(centerX, thumbY)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.75f),
            radius = 3.dp.toPx(),
            center = Offset(centerX, thumbY)
        )
    }
}
