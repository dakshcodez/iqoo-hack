package com.gharparakh.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OnsetDetectorTest {
    private val sr = 48_000

    private fun detectAll(signal: FloatArray, block: Int = 960, config: OnsetConfig = OnsetConfig(sampleRate = sr)): List<Long> {
        val d = OnsetDetector(config)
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

    /** Quiet room hiss with loud 40 to 120 ms bursts of noise, like syllables of nearby speech. */
    private fun burstyNoise(seconds: Double, seed: Int = 3): FloatArray {
        val x = Synth.noise(sr, seconds, 0.0005, seed)
        val r = kotlin.random.Random(seed)
        var i = sr / 2
        while (i < x.size) {
            val len = (sr * (0.04 + 0.08 * r.nextDouble())).toInt()
            val rise = (sr * 0.004).toInt() // fast enough to pass the knock gate, like a plosive
            val amp = 0.01 + 0.02 * r.nextDouble()
            for (j in 0 until len) {
                if (i + j >= x.size) break
                val env = minOf(1.0, j.toDouble() / rise) * kotlin.math.exp(-j.toDouble() / len)
                x[i + j] += (amp * env * (r.nextDouble() * 2 - 1) * kotlin.math.sqrt(3.0)).toFloat()
            }
            i += len + (sr * (0.03 + 0.12 * r.nextDouble())).toInt()
        }
        return x
    }

    @Test
    fun busyRoomThresholdCutsOnsetsFromBurstyNoise() {
        val noise = burstyNoise(20.0)
        val plain = detectAll(noise, config = OnsetConfig(sampleRate = sr, busyMarginDb = -1000.0)).size
        val busy = detectAll(noise).size
        assertTrue("busy=$busy plain=$plain", busy * 2 < plain)
    }

    @Test
    fun knocksStillCountInBurstyNoise() {
        // Taps 30 dB over the bursts are still found with the busy-room threshold.
        val signal = burstyNoise(10.0, seed = 5)
        val truth = (0 until 8).map { (sr * (1.0 + it * 1.1)).toInt() }
        truth.forEach { Synth.mix(signal, Synth.tap(sr, 2000.0, 8.0, amplitude = 0.6), it) }
        val found = detectAll(signal)
        truth.forEach { t -> assertTrue("tap at $t", found.any { abs(it - t) <= sr * 0.02 }) }
    }

    @Test
    fun fastTapsOfVaryingLevelAreAllFound() {
        // Knock frames are left out of the busy percentile, so a run of loud ringing taps does not
        // raise the bar above a quieter one that follows.
        val signal = Synth.noise(sr, 6.0, 0.0005)
        val truth = (0 until 10).map { (sr * (0.5 + it * 0.45)).toInt() }
        truth.forEachIndexed { k, t ->
            Synth.mix(signal, Synth.tap(sr, 700.0, 40.0, amplitude = if (k % 3 == 2) 0.05 else 0.6), t)
        }
        val found = detectAll(signal)
        assertEquals(truth.size, found.size)
        val noHold = detectAll(signal, config = OnsetConfig(sampleRate = sr, eventHoldMs = 0.0))
        assertTrue("without the hold: ${noHold.size}", noHold.size < truth.size)
    }

    @Test
    fun aKnockRightAfterAWeakFalseTriggerStillCounts() {
        val signal = Synth.noise(sr, 2.0, 0.0005)
        Synth.mix(signal, Synth.tap(sr, 3000.0, 2.0, amplitude = 0.02), sr / 2) // a click
        Synth.mix(signal, Synth.tap(sr, 2000.0, 8.0, amplitude = 0.6), sr / 2 + sr / 10) // 100 ms later
        assertEquals(2, detectAll(signal).size)
        val withoutOverride = detectAll(signal, config = OnsetConfig(sampleRate = sr, overrideDb = 1000.0))
        assertEquals(1, withoutOverride.size)
    }

    @Test
    fun aTapStartingAtTheEndOfAFrameCountsOnce() {
        // The onset frame holds only the first samples of the knock; its later frames are far
        // louder but must not count as a second knock.
        for (shift in listOf(230, 235, 238)) {
            val signal = Synth.noise(sr, 2.0, 0.0005)
            Synth.mix(signal, Synth.tap(sr, 2000.0, 8.0, amplitude = 0.6), sr / 2 + shift)
            assertEquals("shift $shift", 1, detectAll(signal).size)
        }
    }

    @Test
    fun quietTapsInLoudNoiseAreIgnored() {
        // Taps whose energy sits below the noise floor must not trigger.
        val signal = Synth.noise(sr, 3.0, 0.05)
        val tap = Synth.tap(sr, 2000.0, 8.0, amplitude = 0.02)
        listOf(sr / 2, sr * 3 / 2).forEach { Synth.mix(signal, tap, it) }
        assertTrue(detectAll(signal).isEmpty())
    }

    /**
     * Capture start as described for the iQOO Z10: digital zeros, then live noise with a settling
     * pop [popAtMs] after the first live sample (after the detector's 100 ms warm-up, so only the
     * start-up hold can stop it).
     */
    private fun startUp(popAtMs: Double = 300.0): FloatArray {
        val zeros = FloatArray((sr * 0.285).toInt())
        val live = Synth.noise(sr, 2.5, 0.0006)
        val at = (sr * popAtMs / 1000).toInt()
        for (i in 0 until 480) live[at + i] += (0.05 * kotlin.math.exp(-i / 120.0)).toFloat()
        return zeros + live
    }

    @Test
    fun captureStartPopFiresWithoutTheHold() {
        // Guards the next test: without this, it would pass even if the hold did nothing.
        assertEquals(1, detectAll(startUp(), config = OnsetConfig(sampleRate = sr, startupHoldMs = 0.0)).size)
    }

    @Test
    fun captureStartPopIsNotAnOnsetWithTheStartupHold() {
        val held = detectAll(startUp(), config = OnsetConfig(sampleRate = sr, startupHoldMs = 1_000.0))
        assertTrue("onsets $held", held.isEmpty())
    }

    @Test
    fun aKnockAfterTheStartupHoldIsStillFound() {
        val (taps, truth) = Synth.tapSequence(sr, count = 3, freqHz = 2000.0, tauMs = 8.0)
        val lead = startUp()
        val found = detectAll(lead + taps, config = OnsetConfig(sampleRate = sr, startupHoldMs = 1_000.0))
        assertEquals(truth.size, found.size)
        truth.zip(found).forEach { (t, f) -> assertTrue("onset $f vs ${t + lead.size}", abs(f - (t + lead.size)) <= sr * 0.002) }
    }
}
