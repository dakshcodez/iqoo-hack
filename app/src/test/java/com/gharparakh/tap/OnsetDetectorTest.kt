package com.gharparakh.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OnsetDetectorTest {
    private val sr = 48_000

    private fun detectAll(signal: FloatArray, block: Int = 960): List<Long> {
        val d = OnsetDetector(OnsetConfig(sampleRate = sr))
        val out = mutableListOf<Long>()
        var i = 0
        while (i < signal.size) {
            val n = minOf(block, signal.size - i)
            out += d.process(signal, i, n)
            i += n
        }
        return out
    }

    @Test
    fun findsEveryTapWithinTwoMilliseconds() {
        val (signal, truth) = Synth.tapSequence(sr, count = 10, freqHz = 2000.0, tauMs = 8.0)
        val found = detectAll(signal)
        assertEquals(truth.size, found.size)
        truth.zip(found).forEach { (t, f) -> assertTrue("onset $f vs $t", abs(f - t) <= sr * 0.002) }
    }

    @Test
    fun blockSizeDoesNotChangeResults() {
        val (signal, _) = Synth.tapSequence(sr, count = 5, freqHz = 900.0, tauMs = 30.0)
        assertEquals(detectAll(signal, 960), detectAll(signal, 333))
    }

    @Test
    fun silenceAndSteadyNoiseGiveNoOnsets() {
        assertTrue(detectAll(FloatArray(sr * 3)).isEmpty())
        assertTrue(detectAll(Synth.noise(sr, 3.0, 0.01)).isEmpty())
    }

    @Test
    fun debounceSuppressesASecondHitWithin250ms() {
        val signal = Synth.noise(sr, 2.0, 0.001)
        val tap = Synth.tap(sr, 2000.0, 5.0)
        Synth.mix(signal, tap, sr / 2)
        Synth.mix(signal, tap, sr / 2 + sr / 10) // 100 ms later: a bounce, not a new tap
        Synth.mix(signal, tap, sr / 2 + sr / 2) // 500 ms later: a new tap
        assertEquals(2, detectAll(signal).size)
    }

    @Test
    fun aBeatingRingFromOneKnockTriggersOnce() {
        // A hollow tile often rings in two close modes. Their beat dips the envelope below the
        // threshold for a few frames after the 250 ms debounce, and that dip must not re-arm the
        // detector: it is still the same knock.
        val signal = Synth.noise(sr, 2.0, 0.001)
        val ring = FloatArray((sr * 0.6).toInt()) { i ->
            val t = i.toDouble() / sr
            (0.25 * kotlin.math.exp(-t / 0.12) * (kotlin.math.sin(2 * Math.PI * 1000 * t) + kotlin.math.sin(2 * Math.PI * 1002 * t))).toFloat()
        }
        Synth.mix(signal, ring, sr / 2)
        assertEquals(1, detectAll(signal).size)
    }

    @Test
    fun quietTapsInLoudNoiseAreIgnored() {
        // Taps whose energy sits below the noise floor must not trigger.
        val signal = Synth.noise(sr, 3.0, 0.05)
        val tap = Synth.tap(sr, 2000.0, 8.0, amplitude = 0.02)
        listOf(sr / 2, sr * 3 / 2).forEach { Synth.mix(signal, tap, it) }
        assertTrue(detectAll(signal).isEmpty())
    }
}
