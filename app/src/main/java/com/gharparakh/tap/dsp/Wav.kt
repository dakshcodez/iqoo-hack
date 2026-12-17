package com.gharparakh.tap.dsp

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Mono float audio in [-1, 1] with its sample rate. */
class PcmAudio(val sampleRate: Int, val samples: FloatArray)

/**
 * Minimal WAV reader and writer for tap clips: PCM 16-bit (read and write) and 32-bit float
 * (read). Multi-channel input is mixed down to mono. Pure JVM so tests and the data-collection
 * export share it.
 */
object Wav {
    fun write(out: OutputStream, audio: PcmAudio) {
        val n = audio.samples.size
        val buf = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(audio.sampleRate).putInt(audio.sampleRate * 2).putShort(2).putShort(16)
        buf.put("data".toByteArray()).putInt(n * 2)
        // Same 32768 scale as the reader, so a round trip changes samples by at most half a step.
        for (s in audio.samples) buf.putShort((s * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
        out.write(buf.array())
    }

    fun toBytes(audio: PcmAudio): ByteArray = ByteArrayOutputStream().also { write(it, audio) }.toByteArray()

    fun read(input: InputStream): PcmAudio = read(input.readBytes())

    fun read(bytes: ByteArray): PcmAudio {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "not a WAV file" }
        b.position(12)
        var format = -1
        var channels = 0
        var rate = 0
        var bits = 0
        while (b.remaining() >= 8) {
            val id = ByteArray(4).also { b.get(it) }.let { String(it) }
            val size = b.int
            val start = b.position()
            when (id) {
                "fmt " -> {
                    format = b.short.toInt() and 0xffff
                    channels = b.short.toInt()
                    rate = b.int
                    b.int; b.short
                    bits = b.short.toInt()
                    if (format == 0xFFFE && size >= 26) { // WAVE_FORMAT_EXTENSIBLE: real format in the sub-format GUID
                        b.position(start + 24)
                        format = b.short.toInt() and 0xffff
                    }
                }
                "data" -> {
                    require(channels > 0) { "data chunk before fmt chunk" }
                    val len = minOf(size, b.remaining())
                    return PcmAudio(rate, decode(b, len, format, channels, bits))
                }
            }
            b.position(minOf(b.limit(), start + size + (size and 1)))
        }
        throw IllegalArgumentException("WAV has no data chunk")
    }

    private fun decode(b: ByteBuffer, len: Int, format: Int, channels: Int, bits: Int): FloatArray {
        val frameBytes = channels * bits / 8
        val frames = len / frameBytes
        val out = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += when {
                    format == 1 && bits == 16 -> b.short / 32768f
                    format == 1 && bits == 24 -> {
                        val lo = b.get().toInt() and 0xff
                        val mid = b.get().toInt() and 0xff
                        val hi = b.get().toInt()
                        ((hi shl 16) or (mid shl 8) or lo) / 8388608f
                    }
                    format == 1 && bits == 32 -> b.int / 2147483648f
                    format == 3 && bits == 32 -> b.float
                    else -> throw IllegalArgumentException("unsupported WAV format $format, $bits bits")
                }
            }
            out[f] = sum / channels
        }
        return out
    }
}
