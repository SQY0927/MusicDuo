package com.eq.audio.audio

data class LevelMeters(val samplePeak: Float, val truePeak: Float, val rmsDb: Float, val lufs: Float, val reductionDb: Float)

class NativeEqEngine {
    private var handle: Long = 0

    fun create(sampleRate: Int): Boolean {
        if (handle == 0L) handle = nativeCreate(sampleRate)
        return handle != 0L
    }

    fun setStreamInfo(sampleRate: Int, channels: Int) {
        check(handle != 0L)
        nativeSetStreamInfo(handle, sampleRate, channels)
    }

    fun feedPcm(samples: FloatArray, channels: Int) {
        check(handle != 0L)
        nativeFeedPcm(handle, samples, channels)
    }

    fun setDuration(frames: Long) {
        check(handle != 0L)
        nativeSetDuration(handle, frames)
    }

    fun bufferedFrames(): Long = if (handle == 0L) 0 else nativeBufferedFrames(handle)
    fun clearBuffer() { if (handle != 0L) nativeClearBuffer(handle) }

    fun configure(params: FloatArray) {
        check(handle != 0L)
        nativeConfigure(handle, params)
    }

    fun play(): Boolean = handle != 0L && nativePlay(handle)
    fun pause() { if (handle != 0L) nativePause(handle) }
    fun seekFrame(frame: Long) { if (handle != 0L) nativeSeek(handle, frame) }
    fun positionFrames(): Long = if (handle == 0L) 0 else nativePosition(handle)
    fun durationFrames(): Long = if (handle == 0L) 0 else nativeDuration(handle)
    fun playing(): Boolean = handle != 0L && nativeIsPlaying(handle)
    fun visualization(): FloatArray? {
        if (handle == 0L) return null
        return nativeVisualization(handle)
    }

    fun meters(): LevelMeters? {
        if (handle == 0L) return null
        return nativeMeters(handle)?.let {
            if (it.size < 5) null else LevelMeters(it[0], it[1], it[2], it[3], it[4])
        }
    }

    fun renderBlock(sampleRate: Int, samples: FloatArray, startFrame: Long): FloatArray? {
        check(handle != 0L)
        return nativeRenderBlock(handle, sampleRate, samples, startFrame)
    }

    fun setVolume(value: Float) {
        if (handle != 0L) nativeSetVolume(handle, value)
    }

    fun setLoop(enabled: Boolean) {
        if (handle != 0L) nativeSetLoop(handle, enabled)
    }

    fun release() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0
        }
    }

    private external fun nativeCreate(sampleRate: Int): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetStreamInfo(handle: Long, sampleRate: Int, channels: Int)
    private external fun nativeFeedPcm(handle: Long, samples: FloatArray, channels: Int)
    private external fun nativeBufferedFrames(handle: Long): Long
    private external fun nativeClearBuffer(handle: Long)
    private external fun nativeSetDuration(handle: Long, frames: Long)
    private external fun nativeConfigure(handle: Long, params: FloatArray)
    private external fun nativePlay(handle: Long): Boolean
    private external fun nativePause(handle: Long)
    private external fun nativeSeek(handle: Long, frame: Long)
    private external fun nativePosition(handle: Long): Long
    private external fun nativeDuration(handle: Long): Long
    private external fun nativeIsPlaying(handle: Long): Boolean
    private external fun nativeSetLoop(handle: Long, enabled: Boolean)
    private external fun nativeSetVolume(handle: Long, volume: Float)
    private external fun nativeVisualization(handle: Long): FloatArray?
    private external fun nativeMeters(handle: Long): FloatArray?
    private external fun nativeRenderBlock(handle: Long, sampleRate: Int, samples: FloatArray, startFrame: Long): FloatArray?

    companion object {
        init { System.loadLibrary("nativeeq") }
    }
}
