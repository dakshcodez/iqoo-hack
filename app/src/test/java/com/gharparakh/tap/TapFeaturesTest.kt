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
        assertEquals(48, TapFeatures.NAMES.size)
        assertEquals(TapFeatures.NAMES.size, f.values.size)
        assertTrue(f.values.all { it.isFinite() })
        assertTrue(f.bandwidthHz >= 0.0)
        assertTrue(f.flatnessDb <= 0.1)
    }

    @Test
    fun narrowRingingToneHasSmallerBandwidthAndLowerFlatnessThanBroadbandImpact() {
        val tonal = extractor.extract(window(900.0, 50.0))
        val broad = FloatArray(sr / 5) { idx ->
            val env = kotlin.math.exp(-idx / (sr * 0.004))
            ((kotlin.math.sin(0.31 * idx) + kotlin.math.sin(1.13 * idx) + kotlin.math.sin(2.47 * idx) + kotlin.math.sin(3.89 * idx)) * 0.2 * env).toFloat()
        }.let(extractor::extract)
        assertTrue("tonal bw=${tonal.bandwidthHz} broad bw=${broad.bandwidthHz}", tonal.bandwidthHz < broad.bandwidthHz)
        assertTrue("tonal flat=${tonal.flatnessDb} broad flat=${broad.flatnessDb}", tonal.flatnessDb < broad.flatnessDb)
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
    fun featuresDoNotDependOnTheSampleRate() {
        // AudioCapture falls back to 44.1 kHz, and recorder apps may save either rate. A model
        // trained on one rate must see the same features at the other.
        val a = TapFeatureExtractor(48_000).extract(Synth.tap(48_000, 1500.0, 15.0, lengthMs = 200.0))
        val b = TapFeatureExtractor(44_100).extract(Synth.tap(44_100, 1500.0, 15.0, lengthMs = 200.0))
        TapFeatures.NAMES.forEachIndexed { i, name ->
            if (name.contains("mfcc")) assertEquals(name, a.values[i], b.values[i], 0.25)
        }
        assertEquals(a.values[7], b.values[7], 0.01 * a.values[7])
        assertEquals(a.attackLowDb, b.attackLowDb, 0.5)
        assertEquals(a.attackCentroidHz, b.attackCentroidHz, 0.03 * a.attackCentroidHz)
        assertEquals(a.peakQ, b.peakQ, 0.1 * a.peakQ)
        assertEquals(a.centroidShiftOct, b.centroidShiftOct, 0.05)
        assertEquals("crossings per second of a 1.5 kHz tone", 3000.0, a.values[7], 30.0)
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
    fun attackFeaturesTrackPitch() {
        // A low ring puts its attack below 1 kHz, a high one above it.
        val low = extractor.extract(window(500.0, 20.0))
        val high = extractor.extract(window(4000.0, 20.0))
        assertTrue("low=${low.attackLowDb} high=${high.attackLowDb}", low.attackLowDb > high.attackLowDb + 20)
        assertEquals(500.0, low.attackCentroidHz, 100.0)
        assertTrue(high.attackCentroidHz > 3000)
    }

    @Test
    fun peakQRisesWithLongerRinging() {
        val short = extractor.extract(window(1000.0, 2.0)).peakQ
        val long = extractor.extract(window(1000.0, 60.0)).peakQ
        assertTrue("short=$short long=$long", long > short * 2)
    }

    @Test
    fun centroidShiftIsNegativeWhenTheHighPartDiesFirst() {
        // A high partial that dies in a few ms over a long low ring: the late part is lower.
        val x = window(600.0, 60.0)
        val hi = window(5000.0, 4.0)
        for (i in x.indices) x[i] += hi[i]
        val f = extractor.extract(x)
        assertTrue("shift=${f.centroidShiftOct}", f.centroidShiftOct < -0.3)
        assertEquals(0.0, extractor.extract(window(1000.0, 30.0)).centroidShiftOct, 0.2)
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
