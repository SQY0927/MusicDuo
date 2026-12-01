package com.eq.audio.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eq.audio.AppViewModel
import com.eq.audio.data.EffectCatalog
import com.eq.audio.ui.components.AppSection
import com.eq.audio.ui.components.SettingSwitchRow
import com.eq.audio.ui.components.ValueSlider
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun EffectsScreen(
    vm: AppViewModel,
    modifier: Modifier = Modifier
) {
    val settings by vm.settings.collectAsState()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column {
                Text("音效", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "4 类处理 · 18 个原生效果参数",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            AppSection(title = "EQ 与动态处理") {
                SettingSwitchRow(
                    title = "EQ 总开关",
                    description = "启用或旁路 31 段均衡器",
                    checked = settings.eqEnabled,
                    onCheckedChange = { checked -> vm.updateSettings { it.copy(eqEnabled = checked) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitchRow(
                    title = "柔和模式",
                    description = "降低高频刺激，使听感更平滑",
                    checked = settings.softMode,
                    onCheckedChange = { checked -> vm.updateSettings { it.copy(softMode = checked) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitchRow(
                    title = "动态 EQ",
                    description = "根据信号强度自动调整处理",
                    checked = settings.dynamicEqEnabled,
                    onCheckedChange = { checked -> vm.updateSettings { it.copy(dynamicEqEnabled = checked) } }
                )
                ValueSlider(
                    label = "动态阈值",
                    value = settings.dynamicThreshold,
                    valueRange = -60f..0f,
                    displayValue = String.format(Locale.US, "%.1f dB", settings.dynamicThreshold),
                    onValueChange = { value -> vm.updateSettings { it.copy(dynamicThreshold = value) } },
                    enabled = settings.dynamicEqEnabled
                )
                ValueSlider(
                    label = "动态比率",
                    value = settings.dynamicRatio,
                    valueRange = 1f..40f,
                    displayValue = String.format(Locale.US, "%.1f : 1", settings.dynamicRatio),
                    onValueChange = { value -> vm.updateSettings { it.copy(dynamicRatio = value) } },
                    enabled = settings.dynamicEqEnabled
                )
            }
        }

        item {
            AppSection(title = "声道与空间") {
                Text("声道模式", style = MaterialTheme.typography.bodyLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChannelChip("立体声", "stereo", settings.channelMode) { mode ->
                        vm.updateSettings { it.copy(channelMode = mode) }
                    }
                    ChannelChip("左声道", "left", settings.channelMode) { mode ->
                        vm.updateSettings { it.copy(channelMode = mode) }
                    }
                    ChannelChip("右声道", "right", settings.channelMode) { mode ->
                        vm.updateSettings { it.copy(channelMode = mode) }
                    }
                }
                SettingSwitchRow(
                    title = "环绕声",
                    checked = settings.surroundEnabled,
                    onCheckedChange = { checked -> vm.updateSettings { it.copy(surroundEnabled = checked) } }
                )
                SettingSwitchRow(
                    title = "独立声道",
                    description = "分别调整左右声道增益",
                    checked = settings.splitChannelEnabled,
                    onCheckedChange = { checked -> vm.updateSettings { it.copy(splitChannelEnabled = checked) } }
                )
                ValueSlider(
                    label = "左声道增益",
                    value = settings.leftGain,
                    valueRange = 0f..2f,
                    displayValue = String.format(Locale.US, "%.2f×", settings.leftGain),
                    onValueChange = { value -> vm.updateSettings { it.copy(leftGain = value) } },
                    enabled = settings.splitChannelEnabled
                )
                ValueSlider(
                    label = "右声道增益",
                    value = settings.rightGain,
                    valueRange = 0f..2f,
                    displayValue = String.format(Locale.US, "%.2f×", settings.rightGain),
                    onValueChange = { value -> vm.updateSettings { it.copy(rightGain = value) } },
                    enabled = settings.splitChannelEnabled
                )
            }
        }

        EffectCatalog.categories.forEach { (categoryKey, categoryName) ->
            item {
                AppSection(
                    title = categoryName,
                    subtitle = when (categoryKey) {
                        "basic" -> "频段塑形与基础增强"
                        "spatial" -> "空间、氛围与立体声"
                        "professional" -> "谐波、饱和与动态控制"
                        else -> "输出电平与最终母带"
                    }
                ) {
                    val definitions = EffectCatalog.definitions.filter { it.category == categoryKey }
                    definitions.forEachIndexed { index, definition ->
                        val value = settings.effects[definition.key] ?: EffectCatalog.defaults()[definition.key] ?: 0f
                        ValueSlider(
                            label = definition.name,
                            value = value,
                            valueRange = 0f..definition.max,
                            displayValue = effectDisplayValue(definition.key, value),
                            onValueChange = { updated -> vm.updateEffect(definition.key, updated) }
                        )
                        if (index < definitions.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelChip(
    label: String,
    mode: String,
    currentMode: String,
    onClick: (String) -> Unit
) {
    FilterChip(
        selected = currentMode == mode,
        onClick = { onClick(mode) },
        label = { Text(label) }
    )
}

private fun effectDisplayValue(key: String, value: Float): String = when (key) {
    "outputGain" -> "${value.roundToInt()}%"
    "stereoBalance" -> when {
        abs(value - 50f) < 0.5f -> "居中"
        value < 50f -> "L ${(50f - value).roundToInt()}"
        else -> "R ${(value - 50f).roundToInt()}"
    }
    else -> value.roundToInt().toString()
}
