package com.eq.audio.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eq.audio.AppViewModel
import com.eq.audio.data.Track
import com.eq.audio.ui.components.AppSection
import com.eq.audio.ui.components.ConfirmDialog
import com.eq.audio.ui.components.formatTime
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(
    vm: AppViewModel,
    onPickAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by vm.state.collectAsState()
    val settings by vm.settings.collectAsState()
    val playlist by vm.playlist.collectAsState()
    val busy by vm.busy.collectAsState()
    var showClearDialog by remember { mutableStateOf(false) }
    var visual by remember { mutableStateOf(FloatArray(192)) }
    var shuffleEnabled by rememberSaveable { mutableStateOf(state.shuffle) }

    LaunchedEffect(state.currentTrack?.id) {
        while (true) {
            vm.visualization()?.let { visual = it }
            delay(100)
        }
    }

    val loopEnabled = settings.loopEnabled
    val duration = state.durationMs.coerceAtLeast(0L)
    val progress = if (duration > 0L) {
        (state.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val volume = state.volume.coerceIn(0f, 1f)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("播放", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "本地解码 · 31 段原生 EQ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(onClick = onPickAudio, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("选歌")
                }
            }
        }

        item { NowPlayingCard(state.currentTrack, state.isPlaying, progress, visual) }

        item {
            AppSection(title = "播放控制", subtitle = "拖动进度条定位，双击页面中的 EQ 频段可归零") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatTime(state.positionMs), style = MaterialTheme.typography.labelMedium)
                        Text(formatTime(duration), style = MaterialTheme.typography.labelMedium)
                    }
                    Slider(
                        value = progress,
                        onValueChange = vm::seekTo,
                        enabled = state.currentTrack != null && duration > 0L
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TransportButton(
                            selected = shuffleEnabled,
                            onClick = {
                                shuffleEnabled = !shuffleEnabled
                                vm.setShuffle(shuffleEnabled)
                            },
                            contentDescription = if (shuffleEnabled) "关闭随机播放" else "开启随机播放"
                        ) { Icon(Icons.Outlined.Shuffle, contentDescription = null) }
                        IconButton(
                            onClick = vm::previous,
                            enabled = playlist.isNotEmpty()
                        ) { Icon(Icons.Outlined.SkipPrevious, contentDescription = "上一首") }
                        FilledIconButton(
                            onClick = {
                                if (state.currentTrack == null) {
                                    playlist.firstOrNull()?.let(vm::playTrack)
                                } else {
                                    vm.togglePlay()
                                }
                            },
                            modifier = Modifier.size(64.dp),
                            enabled = state.currentTrack != null || playlist.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (state.isPlaying) "暂停" else "播放",
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(
                            onClick = vm::next,
                            enabled = playlist.isNotEmpty()
                        ) { Icon(Icons.Outlined.SkipNext, contentDescription = "下一首") }
                        TransportButton(
                            selected = loopEnabled,
                            onClick = { vm.setLoop(!loopEnabled) },
                            contentDescription = if (loopEnabled) "关闭循环" else "开启循环"
                        ) { Icon(Icons.Outlined.Repeat, contentDescription = null) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        TextButton(
                            onClick = vm::stop,
                            enabled = state.currentTrack != null || state.positionMs > 0L
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止")
                        }
                    }
                }
            }
        }

        item {
            AppSection(title = "音量", subtitle = "调整当前播放音量，不影响导出增益") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = String.format(Locale.US, "%d%%", volume.times(100f).toInt()),
                        modifier = Modifier.width(58.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Slider(
                        modifier = Modifier.weight(1f),
                        value = volume,
                        onValueChange = vm::setVolume,
                        valueRange = 0f..1f
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("播放列表", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${playlist.size} 首本地音频",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { showClearDialog = true },
                    enabled = playlist.isNotEmpty() && !busy
                ) {
                    Icon(Icons.Outlined.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("清空")
                }
            }
        }

        if (playlist.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(38.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("播放列表为空", fontWeight = FontWeight.SemiBold)
                        Text(
                            "点击“选歌”，通过系统文件选择器添加本地音频",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(playlist, key = { it.id }) { track ->
                PlaylistRow(
                    track = track,
                    isCurrent = state.currentTrack?.id == track.id,
                    isPlaying = state.currentTrack?.id == track.id && state.isPlaying,
                    onPlay = { vm.playTrack(track) },
                    onRemove = { vm.removeTrack(track) }
                )
            }
        }
    }

    if (showClearDialog) {
        ConfirmDialog(
            title = "清空播放列表？",
            text = "这只会移除列表中的曲目，不会删除设备上的音频文件。",
            confirmText = "清空",
            onConfirm = {
                vm.clearPlaylist()
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false }
        )
    }
}

@Composable
private fun NowPlayingCard(track: Track?, isPlaying: Boolean, progress: Float, visual: FloatArray) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(252.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFF304B86),
                        Color(0xFF1C2947),
                        Color(0xFF16382F)
                    )
                )
            )
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isPlaying) "正在播放" else "当前曲目",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = track?.name ?: "尚未选择音频",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track?.let {
                        buildString {
                            if (it.sampleRate > 0) append("${it.sampleRate / 1000.0} kHz")
                            if (it.channels > 0) {
                                if (isNotEmpty()) append(" · ")
                                append(if (it.channels == 1) "单声道" else "立体声")
                            }
                        }.ifBlank { "本地音频" }
                    } ?: "从播放列表选择一首歌曲开始",
                    color = Color.White.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            VisualizerStrip(visual)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }
    }
}

@Composable
private fun VisualizerStrip(values: FloatArray) {
    Canvas(modifier = Modifier.fillMaxWidth().height(58.dp)) {
        val waveHeight = size.height * 0.36f
        val waveCenter = waveHeight / 2f
        for (i in 1 until 128) {
            val x1 = size.width * (i - 1) / 127f
            val x2 = size.width * i / 127f
            val y1 = waveCenter - values.getOrElse(i - 1) { 0f }.coerceIn(0f, 1f) * waveHeight * 0.45f
            val y2 = waveCenter - values.getOrElse(i) { 0f }.coerceIn(0f, 1f) * waveHeight * 0.45f
            drawLine(Color.White.copy(alpha = 0.55f), Offset(x1, y1), Offset(x2, y2), strokeWidth = 1.5.dp.toPx())
        }
        val barWidth = size.width / 64f
        for (i in 0 until 64) {
            val magnitude = values.getOrElse(128 + i) { 0f }.coerceIn(0f, 1f)
            val height = magnitude * size.height * 0.5f
            drawLine(
                Color(0xFF9FC4FF).copy(alpha = 0.78f),
                Offset((i + 0.5f) * barWidth, size.height),
                Offset((i + 0.5f) * barWidth, size.height - height),
                strokeWidth = (barWidth * 0.55f).coerceAtLeast(1f)
            )
        }
    }
}

@Composable
private fun TransportButton(
    selected: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    content: @Composable () -> Unit
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    }
    val tint = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides tint) {
            content()
        }
    }
}

@Composable
private fun PlaylistRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isCurrent) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        },
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPlay)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(formatTime(track.durationMs))
                        if (track.sampleRate > 0) {
                            append(" · ")
                            append(String.format(Locale.US, "%.1f kHz", track.sampleRate / 1000.0))
                        }
                        if (track.channels > 0) append(" · ${if (track.channels == 1) "单声道" else "立体声"}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "从播放列表移除 ${track.name}",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
