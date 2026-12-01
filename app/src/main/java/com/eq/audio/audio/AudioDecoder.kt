package com.eq.audio.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class DecodedAudio(
    val samples: FloatArray,
    val channels: Int,
    val sampleRate: Int,
    val durationMs: Long
) {
    val frames get() = samples.size / channels
}

data class DecodedBlock(val samples: FloatArray, val startFrame: Long)

class AudioDecoder(private val context: Context) {
    fun decode(uri: Uri, onProgress: (Float) -> Unit = {}): DecodedAudio {
        var format: DecodedFormat? = null
        var output = floatArrayOf()
        decodeBlocks(uri, blockFrames = 1_000_000, onMetadata = { format = it }, onBlock = { block ->
            output += block.samples
        }, onProgress = onProgress)
        val decodedFormat = checkNotNull(format)
        return DecodedAudio(output, decodedFormat.channels, decodedFormat.sampleRate, decodedFormat.durationMs)
    }

    fun decodeBlocks(
        uri: Uri,
        blockFrames: Int = 65_536,
        onMetadata: (DecodedFormat) -> Unit,
        onBlock: (DecodedBlock) -> Unit,
        onProgress: (Float) -> Unit = {},
        seekFrame: Long = 0L
    ): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("未找到音频轨道")
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("音频格式无效")
            val inputChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val channels = inputChannels.coerceAtMost(2)
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            if (seekFrame > 0) extractor.seekTo(seekFrame * 1_000_000L / sampleRate, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            onMetadata(DecodedFormat(channels, sampleRate, if (durationUs > 0) durationUs / 1000 else 0))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pending = FloatArray(blockFrames * channels)
            var pendingFrames = 0
            var totalFrames = 0L
            var lastProgress = -1f
            var skippedFrames = seekFrame
            val emit = {
                if (pendingFrames > 0) {
                    val skip = skippedFrames.coerceAtMost(pendingFrames.toLong()).toInt()
                    skippedFrames -= skip
                    val emittedFrames = pendingFrames - skip
                    if (emittedFrames > 0) {
                        onBlock(DecodedBlock(pending.copyOfRange(skip * channels, pendingFrames * channels), totalFrames))
                        totalFrames += emittedFrames
                    }
                    pendingFrames = 0
                }
            }
            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outputIndex >= 0) {
                    val data = codec.getOutputBuffer(outputIndex)!!
                    data.position(info.offset)
                    data.limit(info.offset + info.size)
                    data.order(ByteOrder.LITTLE_ENDIAN)
                    appendPcm(data, pcmEncoding, inputChannels, channels, pending) { frames ->
                        if (pendingFrames + frames > blockFrames) emit()
                        System.arraycopy(pendingScratch, 0, pending, pendingFrames * channels, frames * channels)
                        pendingFrames += frames
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (durationUs > 0) {
                        val progress = (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f)
                        if (progress - lastProgress > 0.02f || progress == 1f) {
                            lastProgress = progress
                            onProgress(progress)
                        }
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outputFormat = codec.outputFormat
                    if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE) && outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) != sampleRate) {
                        error("解码器改变了采样率，暂不支持该音频")
                    }
                }
            }
            emit()
            if (totalFrames == 0L) error("音频解码结果为空")
            onProgress(1f)
            return totalFrames
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private val pendingScratch = FloatArray(65_536 * 2)

    private fun appendPcm(
        data: ByteBuffer,
        encoding: Int,
        inputChannels: Int,
        outputChannels: Int,
        output: FloatArray,
        emit: (Int) -> Unit
    ) {
        var frames = 0
        fun append(left: Float, right: Float) {
            pendingScratch[frames * outputChannels] = left
            if (outputChannels == 2) pendingScratch[frames * outputChannels + 1] = right
            frames++
            if (frames == 65_536) {
                emit(frames)
                frames = 0
            }
        }
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> while (data.remaining() >= 4) {
                val left = data.float.sanitize()
                val right = if (inputChannels > 1) data.float.sanitize() else left
                append(left, right)
            }
            AudioFormat.ENCODING_PCM_8BIT -> while (data.hasRemaining()) {
                val left = (data.get().toInt() and 0xff) / 128f - 1f
                val right = if (inputChannels > 1) (data.get().toInt() and 0xff) / 128f - 1f else left
                append(left, right)
            }
            AudioFormat.ENCODING_PCM_24BIT -> while (data.remaining() >= 3) {
                val left = read24(data) / 8388608f
                val right = if (inputChannels > 1) read24(data) / 8388608f else left
                append(left, right)
            }
            else -> while (data.remaining() >= 4) {
                val left = data.short / 32768f
                val right = if (inputChannels > 1) data.short / 32768f else left
                append(left, right)
            }
        }
        if (frames > 0) emit(frames)
    }

    private fun read24(data: ByteBuffer): Int =
        (data.get().toInt() and 0xff) or ((data.get().toInt() and 0xff) shl 8) or (data.short.toInt() shl 16)

    private fun Float.sanitize(): Float = if (isFinite()) coerceIn(-1f, 1f) else 0f

    fun importAudio(uri: Uri): TrackImport {
        val name = queryDisplayName(uri)
        val directory = File(context.filesDir, "audio").apply { mkdirs() }
        val destination = File(directory, "${System.nanoTime()}.audio")
        context.contentResolver.openInputStream(uri)?.use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        } ?: error("无法读取所选音频")
        return TrackImport(destination, name)
    }

    private fun queryDisplayName(uri: Uri): String {
        val fallback = uri.lastPathSegment?.substringAfterLast('/') ?: "未命名音频"
        return runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) ?: fallback else fallback
            } ?: fallback
        }.getOrDefault(fallback)
    }
}

data class DecodedFormat(val channels: Int, val sampleRate: Int, val durationMs: Long)
data class TrackImport(val file: File, val name: String)

fun audioManager(context: Context): AudioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

private var focusRequest: AudioManager.AudioFocusRequest? = null

fun requestAudioFocus(context: Context): Boolean {
    val manager = audioManager(context)
    if (focusRequest != null) return true
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    val request = AudioManager.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { }
        .build()
    return if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
        focusRequest = request
        true
    } else false
}

fun abandonAudioFocus(context: Context) {
    focusRequest?.let { audioManager(context).abandonAudioFocusRequest(it) }
    focusRequest = null
}
