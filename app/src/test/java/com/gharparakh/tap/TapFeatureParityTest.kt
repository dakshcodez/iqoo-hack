package com.gharparakh.tap

import com.gharparakh.tap.dsp.Wav
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * The learned classifier is trained on features from ml/tap/features.py and runs on features
 * from TapFeatures.kt, so the two must agree. The fixture comes from ml/tap/parity_fixture.py.
 */
class TapFeatureParityTest {
    @Test
    fun kotlinMatchesPythonOnTheFixture() {
        val audio = javaClass.getResourceAsStream("/tap/parity.wav")!!.use { Wav.read(it) }
        val lines = javaClass.getResourceAsStream("/tap/parity_expected.csv")!!.bufferedReader().readLines()
        val header = lines.first().split(",")
        assertEquals(listOf("onset") + TapFeatures.NAMES, header)
        val expected = lines.drop(1).filter { it.isNotBlank() }.map { row -> row.split(",").map { it.toDouble() } }

        val segmenter = TapSegmenter(OnsetConfig(sampleRate = audio.sampleRate))
        val windows = segmenter.process(audio.samples)
        assertEquals("tap count", expected.size, windows.size)

        val extractor = TapFeatureExtractor(audio.sampleRate)
        windows.zip(expected).forEachIndexed { t, (w, exp) ->
            assertEquals("onset of tap $t", exp[0].toLong(), w.onsetIndex)
            val got = extractor.extract(w.afterOnset()).values
            TapFeatures.NAMES.forEachIndexed { i, name ->
                val e = exp[i + 1]
                val tol = 1e-6 * max(1.0, abs(e))
                assertEquals("tap $t $name", e, got[i], tol)
            }
        }
    }
}
