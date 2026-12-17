package com.gharparakh.tap

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthetic test signals. These check that the code does what it says (onsets found, decay
 * measured); they say nothing about real tiles and must never be reported as accuracy.
 */
object Synth {
    /** A tap modelled as a damped sine: [freqHz] ringing with envelope time constant [tauMs]. */
    fun tap(sampleRate: Int, freqHz: Double, tauMs: Double, amplitude: Double = 0.5, lengthMs: Double = 300.0): FloatArray {
        val n = (sampleRate * lengthMs / 1000).toInt()
        val tau = tauMs / 1000
        return FloatArray(n) { i ->
            val t = i.toDouble() / sampleRate
            (amplitude * exp(-t / tau) * sin(2 * PI * freqHz * t)).toFloat()
        }
    }

    fun noise(sampleRate: Int, seconds: Double, rms: Double, seed: Int = 1): FloatArray {
        val r = Random(seed)
        // Uniform noise in [-a, a] has RMS a / sqrt(3).
        val a = rms * kotlin.math.sqrt(3.0)
        return FloatArray((sampleRate * seconds).toInt()) { ((r.nextDouble() * 2 - 1) * a).toFloat() }
    }

    /** Adds [tap] into [signal] starting at sample [at]. */
    fun mix(signal: FloatArray, tap: FloatArray, at: Int) {
        for (i in tap.indices) if (at + i < signal.size) signal[at + i] += tap[i]
    }

    /** [count] taps 1 s apart starting at 0.5 s on top of quiet noise; returns signal and true onsets. */
    fun tapSequence(
        sampleRate: Int, count: Int, freqHz: Double, tauMs: Double,
        noiseRms: Double = 0.001, spacingS: Double = 1.0,
    ): Pair<FloatArray, List<Int>> {
        val total = 0.5 + count * spacingS + 0.5
        val signal = noise(sampleRate, total, noiseRms)
        val onsets = (0 until count).map { ((0.5 + it * spacingS) * sampleRate).toInt() }
        val t = tap(sampleRate, freqHz, tauMs)
        onsets.forEach { mix(signal, t, it) }
        return signal to onsets
    }
}
