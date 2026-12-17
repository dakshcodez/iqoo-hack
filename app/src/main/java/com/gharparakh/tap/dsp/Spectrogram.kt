package com.gharparakh.tap.dsp

import kotlin.math.log10
import kotlin.math.max

/**
 * Streaming STFT for the live spectrogram strip (ARCHITECTURE.md 5.1: 1024-point FFT, hop 256).
 * Feed audio with [process]; each completed hop yields one column of [bins] values in dB,
 * downsampled from the FFT bins onto a log-frequency axis so the strip is readable on a phone.
 */
class Spectrogram(
    val sampleRate: Int,
    val fftSize: Int = 1024,
    val hop: Int = 256,
    val bins: Int = 64,
    val minHz: Double = 60.0,
    val maxHz: Double = minOf(16_000.0, sampleRate / 2.0),
) {
    private val fft = Fft(fftSize)
    private val window = Fft.hann(fftSize)
    private val ring = FloatArray(fftSize)
    private val frame = FloatArray(fftSize)
    private var pos = 0
    private var filled = 0
    /** Starts one short of a hop so the first column comes out as soon as the frame is full. */
    private var sinceHop = hop - 1

    /** For each output bin, the FFT bin range [lo, hi) it averages. */
    private val ranges: Array<IntRange> = Array(bins) { b ->
        val binHz = sampleRate.toDouble() / fftSize
        val ratio = maxHz / minHz
        val lo = minHz * Math.pow(ratio, b.toDouble() / bins)
        val hi = minHz * Math.pow(ratio, (b + 1).toDouble() / bins)
        val kLo = (lo / binHz).toInt().coerceIn(0, fftSize / 2)
        val kHi = max(kLo + 1, (hi / binHz).toInt()).coerceAtMost(fftSize / 2 + 1)
        kLo until kHi
    }

    /** Returns the columns completed by this block (oldest first). Each column is [bins] dB values. */
    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<FloatArray> {
        var out: MutableList<FloatArray>? = null
        for (i in 0 until length) {
            ring[pos] = samples[offset + i]
            pos = (pos + 1) % fftSize
            if (filled < fftSize) filled++
            if (filled == fftSize && ++sinceHop >= hop) {
                sinceHop = 0
                (out ?: mutableListOf<FloatArray>().also { out = it }).add(column())
            }
        }
        return out ?: emptyList()
    }

    private fun column(): FloatArray {
        // Unroll the ring so the oldest sample comes first.
        System.arraycopy(ring, pos, frame, 0, fftSize - pos)
        System.arraycopy(ring, 0, frame, fftSize - pos, pos)
        val power = fft.powerSpectrum(frame, window)
        val norm = (fftSize / 2.0) * (fftSize / 2.0)
        return FloatArray(bins) { b ->
            var s = 0.0
            for (k in ranges[b]) s += power[k]
            val mean = s / ranges[b].count() / norm
            (10.0 * log10(mean + 1e-12)).toFloat()
        }
    }
}
