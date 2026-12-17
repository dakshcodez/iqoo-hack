package com.gharparakh.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class TapFeaturesTest {
    private val sr = 48_000
    private val extractor = TapFeatureExtractor(sr)
    private fun window(freq: Double, tauMs: Double) = Synth.tap(sr, freq, tauMs, lengthMs = 200.0)

    @Test
    fun vectorHasTheContractLength() {
        val f = extractor.extract(window(1000.0, 10.0))
        assertEquals(42, TapFeatures.NAMES.size)
        assertEquals(TapFeatures.NAMES.size, f.values.size)
        assertTrue(f.values.all { it.isFinite() })
    }

    @Test
    fun decayMatchesTheEnvelopeTimeConstant() {
        // Energy envelope falls as exp(-2t/tau), so -20 dB is reached at tau * ln(100) / 2.
        for (tau in listOf(5.0, 10.0, 30.0)) {
            val expected = tau * ln(100.0) / 2
            val got = extractor.extract(window(2000.0, tau)).decayMs
            assertEquals("tau=$tau", expected, got, 2.5)
        }
    }

    @Test
    fun dominantFrequencyFindsTheRingingTone() {
        for (freq in listOf(400.0, 1500.0, 6000.0)) {
            val got = extractor.extract(window(freq, 20.0)).dominantHz
            assertEquals("f=$freq", freq, got, sr / 16384.0 * 2)
        }
    }

    @Test
    fun longerRingingRaisesTheRingRatio() {
        val short = extractor.extract(window(1000.0, 5.0)).ringRatioDb
        val long = extractor.extract(window(1000.0, 60.0)).ringRatioDb
        assertTrue("short=$short long=$long", long > short + 20)
    }

    @Test
    fun centroidTracksPitch() {
        val low = extractor.extract(window(500.0, 20.0)).centroidHz
        val high = extractor.extract(window(5000.0, 20.0)).centroidHz
        assertTrue(high > low)
    }

    @Test
    fun silenceDoesNotProduceNaN() {
        val f = extractor.extract(FloatArray(sr / 5))
        assertTrue(f.values.all { it.isFinite() })
    }

    @Test
    fun worksAt44100() {
        val f = TapFeatureExtractor(44_100).extract(Synth.tap(44_100, 1000.0, 10.0, lengthMs = 200.0))
        assertEquals(1000.0, f.dominantHz, 44_100 / 8192.0 * 2)
    }
}
