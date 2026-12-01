package com.eq.audio.audio

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavWriter {
    class StreamingWriter(
        private val output: OutputStream,
        private val sampleRate: Int,
        private val format: String,
        private val channels: Int = 2
    ) : AutoCloseable {
        private val bytesPerSample = when (format) { "wav24" -> 3; "wav32" -> 4; else -> 2 }
        private val formatTag = if (format == "wav32") 3 else 1
        private var frames = 0L
        private val buffer = ByteBuffer.allocate(65_536).order(ByteOrder.LITTLE_ENDIAN)

        init {
            val ds64Size = 28
            val header = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN)
            header.put('R'.code.toByte()); header.put('F'.code.toByte()); header.put('6'.code.toByte()); header.put('4'.code.toByte())
            header.putInt(-1)
            header.put('W'.code.toByte()); header.put('A'.code.toByte()); header.put('V'.code.toByte()); header.put('E'.code.toByte())
            header.put('d'.code.toByte()); header.put('s'.code.toByte()); header.put('6'.code.toByte()); header.put('4'.code.toByte())
            header.putInt(ds64Size); header.putLong(-1); header.putLong(-1); header.putLong(-1); header.putInt(0)
            header.put('f'.code.toByte()); header.put('m'.code.toByte()); header.put('t'.code.toByte()); header.put(' '.code.toByte())
            header.putInt(16); header.putShort(formatTag.toShort()); header.putShort(channels.toShort()); header.putInt(sampleRate)
            header.putInt(sampleRate * channels * bytesPerSample); header.putShort((channels * bytesPerSample).toShort()); header.putShort((bytesPerSample * 8).toShort())
            header.put('d'.code.toByte()); header.put('a'.code.toByte()); header.put('t'.code.toByte()); header.put('a'.code.toByte()); header.putInt(-1)
            output.write(header.array())
        }

        fun write(samples: FloatArray) {
            samples.forEach { raw ->
                if (buffer.remaining() < 4) flushBuffer()
                val sample = if (raw.isFinite()) raw else 0f
                when (format) {
                    "wav24" -> {
                        val value = Math.round(sample.coerceIn(-1f, 1f).let { if (it < 0) it * 8388608 else it * 8388607 }).toInt()
                        buffer.put((value and 0xff).toByte()); buffer.put((value shr 8 and 0xff).toByte()); buffer.put((value shr 16).toByte())
                    }
                    "wav32" -> buffer.putFloat(sample)
                    else -> buffer.putShort(Math.round(sample.coerceIn(-1f, 1f).let { if (it < 0) it * 32768 else it * 32767 }).toShort())
                }
            }
            frames += samples.size / channels
        }

        private fun flushBuffer() {
            buffer.flip(); output.write(buffer.array(), 0, buffer.position()); buffer.clear()
        }

        override fun close() {
            flushBuffer(); output.flush()
            val dataSize = frames * channels * bytesPerSample
            if (output is java.io.FileOutputStream) {
                val channel = output.channel
                writeLong(channel, 24, -1L)
                writeLong(channel, 28, dataSize)
                writeLong(channel, 36, frames)
                writeInt(channel, 76, dataSize)
                writeInt(channel, 4, dataSize + 72)
            }
        }

        private fun writeLong(channel: java.nio.channels.FileChannel, offset: Long, value: Long) {
            val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
            channel.write(ByteBuffer.wrap(bytes), offset)
        }

        private fun writeInt(channel: java.nio.channels.FileChannel, offset: Long, value: Int) {
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
            channel.write(ByteBuffer.wrap(bytes), offset)
        }
    }

    fun write(
        output: OutputStream,
        samples: FloatArray,
        sampleRate: Int,
        format: String,
        channels: Int = 2,
        onProgress: (Float) -> Unit = {}
    ) {
        val bytesPerSample = when (format) { "wav24" -> 3; "wav32" -> 4; else -> 2 }
        val formatTag = if (format == "wav32") 3 else 1
        val dataSize = samples.size.toLong() * bytesPerSample
        require(dataSize <= Int.MAX_VALUE - 36L) { "音频超过 WAV 4 GB 限制" }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
            putInt(36 + dataSize.toInt())
            put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
            put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
            putInt(16); putShort(formatTag.toShort()); putShort(channels.toShort()); putInt(sampleRate)
            putInt(sampleRate * channels * bytesPerSample); putShort((channels * bytesPerSample).toShort()); putShort((bytesPerSample * 8).toShort())
            put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte()); putInt(dataSize.toInt())
        }
        output.write(header.array())
        val buffer = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEachIndexed { index, raw ->
            if (buffer.remaining() < 4) {
                buffer.flip(); output.write(buffer.array(), 0, buffer.position()); buffer.clear()
            }
            val sample = if (format != "wav32" && raw.isFinite()) raw.coerceIn(-1f, 1f) else if (raw.isFinite()) raw else 0f
            when (format) {
                "wav24" -> {
                    val value = Math.round(if (sample < 0) sample * 8388608 else sample * 8388607).toInt()
                    buffer.put((value and 0xff).toByte()); buffer.put((value shr 8 and 0xff).toByte()); buffer.put((value shr 16).toByte())
                    3
                }
                "wav32" -> { buffer.putFloat(sample); 4 }
                else -> { buffer.putShort(Math.round(if (sample < 0) sample * 32768 else sample * 32767).toShort()); 2 }
            }
            if (index % 65536 == 0) onProgress(index.toFloat() / samples.size)
        }
        buffer.flip(); output.write(buffer.array(), 0, buffer.position())
        output.flush()
        onProgress(1f)
    }
}
