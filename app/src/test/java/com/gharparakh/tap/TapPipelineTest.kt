package com.gharparakh.tap

import com.gharparakh.tap.dsp.Fft
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.SampleRingBuffer
import com.gharparakh.tap.dsp.Spectrogram
import com.gharparakh.tap.dsp.Wav
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TapPipelineTest {
    private val sr = 48_000

    @Test
    fun pipelineEmitsOneEventPerTapWithFullWindows() {
        val (signal, truth) = Synth.tapSequence(sr, count = 4, freqHz = 700.0, tauMs = 40.0)
        val pipeline = TapPipeline(RuleClassifier())
        val events = mutableListOf<TapEvent>()
        var i = 0
        while (i < signal.size) {
            val n = minOf(1024, signal.size - i)
            events += pipeline.process(signal, i, n)
            i += n
        }
        assertEquals(truth.size, events.size)
        events.forEach {
            assertEquals((sr * 0.010).toInt() + (sr * 0.200).toInt(), it.window.samples.size)
            assertEquals(TapVerdict.HOLLOW, it.tap.verdict)
        }
        assertEquals(4, events.last().spot.tapCount)
    }

    @Test
    fun aClippedTapIsUncertainAndLeftOutOfTheSpot() {
        // Clipping at full scale stretches the measured decay and moves the centroid, so the
        // features no longer describe the tile. Such a tap must not count as evidence.
        val signal = Synth.noise(sr, 3.6, 0.001)
        val clean = Synth.tap(sr, 700.0, 40.0)
        val loud = Synth.tap(sr, 700.0, 40.0, amplitude = 8.0).map { it.coerceIn(-1f, 32767f / 32768f) }.toFloatArray()
        Synth.mix(signal, clean, sr / 2)
        Synth.mix(signal, clean, sr * 3 / 2)
        Synth.mix(signal, loud, sr * 5 / 2)
        for (i in signal.indices) signal[i] = signal[i].coerceIn(-1f, 32767f / 32768f)
        val events = TapPipeline(RuleClassifier()).process(signal)
        assertEquals(3, events.size)
        assertTrue(events.take(2).none { it.clipped })
        val last = events.last()
        assertTrue(last.clipped)
        assertEquals(TapVerdict.UNCERTAIN, last.tap.verdict)
        assertEquals(2, last.spot.tapCount)
        assertEquals(TapVerdict.HOLLOW, last.spot.verdict)
    }

    @Test
    fun ringBufferKeepsAbsoluteIndices() {
        val rb = SampleRingBuffer(10)
        rb.write(FloatArray(25) { it.toFloat() })
        assertEquals(25L, rb.writeIndex)
        assertEquals(15L, rb.oldestIndex)
        assertArrayEquals(floatArrayOf(20f, 21f, 22f), rb.read(20, 3), 0f)
        assertTrue(!rb.contains(14, 2))
        assertThrows(IllegalArgumentException::class.java) { rb.read(10, 3) }
        assertArrayEquals(floatArrayOf(23f, 24f), rb.latest(2), 0f)
    }

    @Test
    fun fftFindsASineInTheRightBin() {
        val n = 1024
        val fft = Fft(n)
        val k = 37
        val x = FloatArray(n) { sin(2 * PI * k * it / n).toFloat() }
        val p = fft.powerSpectrum(x)
        assertEquals(k, p.indices.maxByOrNull { p[it] })
        assertEquals((n / 2.0) * (n / 2.0), p[k], 1e-3)
    }

    @Test
    fun wavRoundTrip() {
        val audio = PcmAudio(sr, FloatArray(100) { (it - 50) / 60f })
        val back = Wav.read(Wav.toBytes(audio))
        assertEquals(sr, back.sampleRate)
        assertArrayEquals(audio.samples, back.samples, 1f / 32767f)
    }

    @Test
    fun spectrogramEmitsOneColumnPerHop() {
        val s = Spectrogram(sr, fftSize = 1024, hop = 256, bins = 32)
        val cols = s.process(FloatArray(1024 + 256 * 9))
        assertEquals(10, cols.size)
        assertEquals(32, cols[0].size)
    }

    /** Low rumble that swells over [riseMs] and then fades: fingers or a palm moving on the phone. */
    private fun handlingNoise(riseMs: Double, amplitude: Double = 0.3): FloatArray {
        val n = (sr * 0.3).toInt()
        val rise = riseMs / 1000
        return FloatArray(n) { i ->
            val t = i.toDouble() / sr
            val env = if (t < rise) 0.5 - 0.5 * kotlin.math.cos(PI * t / rise) else kotlin.math.exp(-(t - rise) / 0.04)
            (amplitude * env * sin(2 * PI * 150.0 * t)).toFloat()
        }
    }

    @Test
    fun knockGatePassesTapsAndRejectsSlowSwells() {
        for ((freq, tau) in listOf(700.0 to 40.0, 2500.0 to 5.0, 400.0 to 120.0)) {
            val post = Synth.tap(sr, freq, tau, lengthMs = 200.0)
            // Even a long ring that starts at zero phase reaches half its peak power in the first hops.
            assertTrue(TapKnockGate.riseMs(post, sr) <= 2.0)
            assertTrue(TapKnockGate.isKnock(post, sr))
        }
        assertTrue(TapKnockGate.riseMs(handlingNoise(30.0).copyOfRange(0, sr / 5), sr) > TapKnockGate.MAX_RISE_MS)
        assertTrue(!TapKnockGate.isKnock(handlingNoise(30.0).copyOfRange(0, sr / 5), sr))
    }

    @Test
    fun handlingNoiseIsUncertainAndLeftOutOfTheSpot() {
        // The rule alone calls this low, slowly fading rumble hollow; the knock gate must stop it.
        val signal = Synth.noise(sr, 3.6, 0.001)
        val clean = Synth.tap(sr, 2500.0, 5.0)
        Synth.mix(signal, clean, sr / 2)
        Synth.mix(signal, clean, sr * 3 / 2)
        Synth.mix(signal, handlingNoise(30.0), sr * 5 / 2)
        val events = TapPipeline(RuleClassifier()).process(signal)
        assertEquals(3, events.size)
        assertTrue(events.take(2).none { it.notKnock })
        val last = events.last()
        assertTrue(last.notKnock)
        assertTrue(!last.clipped)
        assertTrue(RuleClassifier().pHollow(last.features) >= TapDecision.HOLLOW_AT)
        assertEquals(TapVerdict.UNCERTAIN, last.tap.verdict)
        assertEquals(2, last.spot.tapCount)
        assertEquals(TapVerdict.SOLID, last.spot.verdict)
    }

    private fun live(signal: FloatArray) = TapPipeline(
        RuleClassifier(), OnsetConfig(sampleRate = sr, startupHoldMs = 1_000.0),
        minPeakDbfs = TapPipeline.LIVE_MIN_PEAK_DBFS, minPeakOverFloorDb = TapPipeline.LIVE_MIN_PEAK_OVER_FLOOR_DB,
    ).let { p -> (signal.indices step 960).flatMap { p.process(signal, it, minOf(960, signal.size - it)) } }

    @Test
    fun steadyRoomNoiseNeverFiresInTheApp() {
        // Noise at -55 dBFS RMS for 6 s, nobody knocking: no event at all, so no verdict.
        assertTrue(live(Synth.noise(sr, 6.0, 0.0018)).isEmpty())
    }

    @Test
    fun slowThumpsAreFoundButNeverGetAVerdictInTheApp() {
        // Handling thumps loud enough to fire the onset detector; the knock gate must reject them.
        val signal = Synth.noise(sr, 6.0, 0.0018)
        for (k in 0 until 5) Synth.mix(signal, handlingNoise(30.0, amplitude = 0.05), sr * (k + 1))
        val events = live(signal)
        assertTrue("no events: the test would pass without exercising the gate", events.isNotEmpty())
        assertTrue("verdicts ${events.map { it.tap.verdict }}", events.all { it.notKnock && it.tap.verdict == TapVerdict.UNCERTAIN })
        assertTrue(events.all { it.spot.verdict == TapVerdict.UNCERTAIN })
    }

    @Test
    fun aKnockTwentyNineDbOverTheFloorGetsAVerdictInTheApp() {
        // A 2 kHz knock peaking at -26 dBFS over a -55 dBFS floor. The 30 dB floor rule called this
        // "not a knock"; real knocks in a noisy flat sit in this range.
        val signal = Synth.noise(sr, 4.0, 0.0018)
        Synth.mix(signal, Synth.tap(sr, 2000.0, 8.0, amplitude = 0.05), sr * 2)
        val events = live(signal)
        assertEquals(1, events.size)
        assertTrue(!events.single().notKnock)
        assertTrue(events.single().tap.verdict != TapVerdict.UNCERTAIN)
    }

    @Test
    fun aClearKnockStillGetsAVerdictInTheApp() {
        val signal = Synth.noise(sr, 4.0, 0.0006)
        Synth.mix(signal, Synth.tap(sr, 700.0, 40.0), sr * 2)
        val events = live(signal)
        assertEquals(1, events.size)
        assertEquals(TapVerdict.HOLLOW, events.single().tap.verdict)
    }

    @Test
    fun mutedOnsetsAreDroppedWithoutAResult() {
        val (signal, truth) = Synth.tapSequence(sr, count = 3, freqHz = 2000.0, tauMs = 8.0)
        val p = TapPipeline(RuleClassifier())
        p.muteUntil(truth[1] + 480L)
        val events = p.process(signal)
        assertEquals(listOf(truth[2].toLong()), events.map { it.window.onsetIndex }.map { o -> truth.minBy { kotlin.math.abs(it - o) }.toLong() })
    }
}
