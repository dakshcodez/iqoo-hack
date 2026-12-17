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
        assertEquals(3, events.last().spot.tapCount)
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
}
