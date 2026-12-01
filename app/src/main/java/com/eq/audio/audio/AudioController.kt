package com.eq.audio.audio

import android.content.Context
import com.eq.audio.data.EqSettings
import com.eq.audio.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

data class QueuedTrack(val track: Track, val file: File, var startFrame: Long = 0, var frames: Long = 0)

data class PlaybackSnapshot(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0
)

object AudioController {
    private lateinit var appContext: Context
    private var engine: NativeEqEngine? = null
    private var settings = EqSettings()
    private val queue = CopyOnWriteArrayList<QueuedTrack>()
    private var durationFrames = 0L
    @Volatile private var volume = 1f
    @Volatile private var loadGeneration = 0L
    @Volatile private var loading = false
    private var pumpThread: Thread? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    suspend fun load(tracks: List<QueuedTrack>, nextSettings: EqSettings, startIndex: Int = 0, autoplay: Boolean = true): PlaybackSnapshot = withContext(Dispatchers.IO) {
        require(tracks.isNotEmpty())
        val generation = ++loadGeneration
        synchronized(this) {
            loading = true
            releaseEngine()
        }
        val activeQueue = tracks.drop(startIndex).onEach { it.startFrame = 0; it.frames = 0 }
        queue += activeQueue
        settings = nextSettings
        var started = false
        pumpThread?.interrupt()
        pumpThread = Thread {
            val target = NativeEqEngine()
            var firstRate = 0
            var firstChannels = 2
            try {
                activeQueue.forEachIndexed { index, item ->
                    AudioDecoder(appContext).decodeBlocks(
                        android.net.Uri.fromFile(item.file),
                        blockFrames = 65_536,
                        onMetadata = { format ->
                            if (index == 0) {
                                check(target.create(format.sampleRate)) { "无法启动低延迟音频引擎" }
                                target.setStreamInfo(format.sampleRate, format.channels)
                                target.configure(settings.nativeParams())
                                target.setVolume(volume)
                                target.setLoop(settings.loopEnabled)
                                synchronized(this@AudioController) {
                                    if (generation == loadGeneration) engine = target
                                }
                                firstRate = format.sampleRate
                                firstChannels = format.channels
                            } else {
                                check(format.sampleRate == firstRate && format.channels == firstChannels) {
                                    "无缝播放需使用相同采样率和声道数，已保留已解码部分"
                                }
                            }
                            item.track = item.track.copy(durationMs = format.durationMs, sampleRate = format.sampleRate, channels = format.channels)
                        },
                        onBlock = { block ->
                            if (generation != loadGeneration || Thread.currentThread().isInterrupted) throw InterruptedException()
                            target.feedPcm(block.samples, firstChannels)
                            item.frames += block.samples.size / firstChannels
                            if (!started && target.bufferedFrames() >= firstRate) {
                                synchronized(this@AudioController) {
                                    if (generation == loadGeneration && autoplay) startLocked()
                                }
                                started = true
                            }
                            while (generation == loadGeneration && target.bufferedFrames() >= firstRate * 4L) {
                                Thread.sleep(8)
                            }
                        }
                    )
                    item.startFrame = durationFrames
                    durationFrames += item.frames
                    target.setDuration(durationFrames)
                }
            } catch (error: Throwable) {
                if (generation == loadGeneration && !started) {
                    synchronized(this@AudioController) { engine = null; loading = false }
                    target.release()
                }
            } finally {
                if (!started) target.release()
            }
        }.apply { name = "eq-stream-decoder"; start() }
        snapshot()
    }

    private var previousSampleRate = 48_000
    private var previousChannels = 2

    @Synchronized
    fun play() {
        val target = engine ?: return
        if (durationFrames > 0 && target.positionFrames() >= durationFrames) seekIndexLocked(0)
        startLocked()
    }

    private fun startLocked() {
        val target = engine ?: return
        if (requestAudioFocus(appContext) && target.play()) PlaybackService.start(appContext)
    }

    @Synchronized
    fun pause() {
        engine?.pause()
        abandonAudioFocus(appContext)
        PlaybackService.stop(appContext)
    }

    @Synchronized
    fun stop() {
        pause()
        engine?.seekFrame(0)
    }

    @Synchronized
    fun seekTo(progress: Float) {
        val target = engine ?: return
        val globalFrame = (durationFrames * progress.coerceIn(0f, 1f)).toLong()
        val index = queue.indexOfFirst { globalFrame in it.startFrame until (it.startFrame + it.frames) }
        if (index >= 0) seekIndexLocked(index, globalFrame - queue[index].startFrame)
    }

    @Synchronized
    fun skipTo(index: Int) {
        if (queue.isEmpty()) return
        val targetIndex = index.coerceIn(0, queue.lastIndex)
        seekIndexLocked(targetIndex, 0)
    }

    @Synchronized
    fun nextTrack(): Track? {
        val current = currentItem() ?: return null
        val index = queue.indexOf(current)
        val next = queue.getOrNull(index + 1) ?: return null
        skipTo(index + 1)
        return next.track
    }

    @Synchronized
    fun currentTrack(): Track? = currentItem()?.track

    private fun currentItem(): QueuedTrack? {
        val frame = engine?.positionFrames() ?: return queue.firstOrNull()
        return queue.firstOrNull { frame in it.startFrame until (it.startFrame + it.frames) }
            ?: queue.lastOrNull()
    }

    private fun seekIndexLocked(index: Int, offset: Long = 0) {
        val target = engine ?: return
        target.seekFrame(queue[index].startFrame + offset)
    }

    @Synchronized
    fun configure(nextSettings: EqSettings) {
        settings = nextSettings
        engine?.configure(nextSettings.nativeParams())
        engine?.setLoop(nextSettings.loopEnabled)
    }

    @Synchronized
    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        engine?.setVolume(volume)
    }

    @Synchronized
    fun getVolume(): Float = volume

    @Synchronized
    fun snapshot(): PlaybackSnapshot {
        val target = engine
        val item = currentItem()
        val sampleRate = item?.track?.sampleRate?.takeIf { it > 0 } ?: 1
        val localFrame = item?.let { (target?.positionFrames() ?: 0) - it.startFrame }?.coerceAtLeast(0) ?: 0
        return PlaybackSnapshot(
            currentTrack = item?.track,
            isPlaying = target?.playing() == true,
            positionMs = if (item == null) 0 else localFrame * 1000L / sampleRate,
            durationMs = if (item == null) 0 else item.frames * 1000L / sampleRate
        )
    }

    @Synchronized
    fun hasEnded(): Boolean {
        val target = engine ?: return false
        return target.durationFrames() > 0 && target.positionFrames() >= target.durationFrames()
    }

    fun visualization(): FloatArray? = engine?.visualization()
    fun meters(): LevelMeters? = engine?.meters()

    suspend fun renderTo(
        track: Track,
        file: File,
        nextSettings: EqSettings,
        sampleRate: Int,
        output: (FloatArray) -> Unit,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.Default) {
        val renderer = NativeEqEngine()
        check(renderer.create(sampleRate)) { "无法启动渲染引擎" }
        try {
            renderer.configure(nextSettings.nativeParams())
            AudioDecoder(appContext).decodeBlocks(
                android.net.Uri.fromFile(file),
                blockFrames = 65_536,
                onMetadata = { renderer.setStreamInfo(it.sampleRate, it.channels) },
                onBlock = { block ->
                    val rendered = renderer.renderBlock(sampleRate, block.samples, block.startFrame)
                        ?: error("音频渲染失败")
                    output(rendered)
                    onProgress((block.startFrame + block.samples.size / (track.channels.takeIf { it > 0 } ?: 2)).toFloat() /
                        (track.durationMs * sampleRate / 1000L).coerceAtLeast(1).toFloat())
                }
            )
        } finally {
            renderer.release()
        }
    }

    @Synchronized
    fun unload() {
        ++loadGeneration
        loading = false
        releaseEngine()
    }

    @Synchronized
    fun release() {
        ++loadGeneration
        releaseEngine()
    }

    private fun releaseEngine() {
        engine?.pause()
        engine?.release()
        engine = null
        queue.clear()
        durationFrames = 0
        previousSampleRate = 48_000
        previousChannels = 2
        abandonAudioFocus(appContext)
        PlaybackService.stop(appContext)
    }
}
