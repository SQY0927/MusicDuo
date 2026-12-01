package com.eq.audio.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eq.audio.AppViewModel
import com.eq.audio.data.ExportFormats
import com.eq.audio.data.SampleRates
import com.eq.audio.ui.components.AppSection
import com.eq.audio.ui.components.ConfirmDialog

@Composable
fun ExportScreen(
    vm: AppViewModel,
    onImportSettings: () -> Unit,
    onExportSettings: () -> Unit,
    onExportAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val settings by vm.settings.collectAsState()
    val busy by vm.busy.collectAsState()
    var resetTarget by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("导出与设置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "渲染当前音轨与 EQ 曲线，或备份完整配置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            AppSection(title = "WAV 导出", subtitle = state.currentTrack?.name ?: "请先在播放页选择音频") {
                Text("位深 / 格式", style = MaterialTheme.typography.bodyLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ExportFormats) { format ->
                        FilterChip(
                            selected = settings.exportFormat == format,
                            onClick = { value -> vm.updateSettings { it.copy(exportFormat = value) } },
                            label = { Text(formatLabel(format)) },
                            enabled = !busy
                        )
                    }
                }
                Text("采样率", style = MaterialTheme.typography.bodyLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SampleRates) { sampleRate ->
                        FilterChip(
                            selected = settings.exportSampleRate == sampleRate,
                            onClick = { value -> vm.updateSettings { it.copy(exportSampleRate = value) } },
                            label = { Text(sampleRateLabel(sampleRate)) },
                            enabled = !busy
                        )
                    }
                }
                state.exportProgress?.let { progress ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "正在导出 ${(progress.coerceIn(0f, 1f) * 100f).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Button(
                    onClick = onExportAudio,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.currentTrack != null && !busy
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                    }
                    Text("导出 WAV")
                }
                if (state.currentTrack == null) {
                    Text(
                        "没有可导出的当前音轨。请先添加并播放一首本地音频。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            AppSection(title = "配置文件", subtitle = "设置文件包含 EQ、音效、声道和导出选项") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.saveSettings() },
                        modifier = Modifier.weight(1f),
                        enabled = !busy
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("保存设置")
                    }
                    OutlinedButton(
                        onClick = { vm.loadSettings(context) },
                        modifier = Modifier.weight(1f),
                        enabled = !busy
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("加载设置")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onImportSettings,
                        modifier = Modifier.weight(1f),
                        enabled = !busy
                    ) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导入设置")
                    }
                    OutlinedButton(
                        onClick = onExportSettings,
                        modifier = Modifier.weight(1f),
                        enabled = !busy
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导出设置")
                    }
                }
            }
        }

        item {
            AppSection(title = "重置", subtitle = "重置操作会立即更新当前处理参数") {
                ResetRow(
                    title = "重置音效",
                    description = "将 18 个效果参数恢复默认值",
                    onClick = { resetTarget = "effects" },
                    enabled = !busy
                )
                ResetRow(
                    title = "重置 EQ",
                    description = "将 31 段增益全部归零",
                    onClick = { resetTarget = "eq" },
                    enabled = !busy
                )
                ResetRow(
                    title = "重置所有",
                    description = "恢复 EQ、音效、声道与导出默认值",
                    onClick = { resetTarget = "all" },
                    enabled = !busy
                )
            }
        }
    }

    resetTarget?.let { target ->
        val title = when (target) {
            "effects" -> "重置全部音效？"
            "eq" -> "重置 31 段 EQ？"
            else -> "重置所有设置？"
        }
        val text = when (target) {
            "effects" -> "所有效果滑杆将恢复到 EffectCatalog 默认值。"
            "eq" -> "所有 31 段增益将恢复为 0 dB。"
            else -> "EQ、音效、声道、动态处理和导出选项都将恢复默认值。"
        }
        ConfirmDialog(
            title = title,
            text = text,
            confirmText = "重置",
            onConfirm = {
                when (target) {
                    "effects" -> vm.resetEffects()
                    "eq" -> vm.resetEq()
                    else -> vm.resetAll()
                }
                resetTarget = null
            },
            onDismiss = { resetTarget = null }
        )
    }
}

@Composable
private fun ResetRow(
    title: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled
    ) {
        Icon(
            imageVector = if (title == "重置所有") Icons.Outlined.DeleteForever else Icons.Outlined.Refresh,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f), horizontalAlignment = androidx.compose.ui.Alignment.Start) {
            Text(title)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatLabel(format: String): String = when (format) {
    "wav16" -> "WAV 16-bit"
    "wav24" -> "WAV 24-bit"
    "wav32" -> "WAV 32-bit float"
    else -> format
}

private fun sampleRateLabel(sampleRate: Int): String =
    if (sampleRate == 0) "原采样率" else "$sampleRate Hz"
