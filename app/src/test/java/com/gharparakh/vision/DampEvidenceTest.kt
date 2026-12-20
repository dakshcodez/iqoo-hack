package com.gharparakh.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DampEvidenceTest {
    private fun wall(w: Int = 80, h: Int = 60, base: Int = 200, noise: Int = 6, patch: Triple<NRect, Int, Int>? = null): ArgbImage {
        val rnd = Random(7)
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            var v = base + rnd.nextInt(-noise, noise + 1)
            patch?.let { (r, value, _) ->
                if (x >= r.left * w && x < r.right * w && y >= r.top * h && y < r.bottom * h) v = value + rnd.nextInt(-noise, noise + 1)
            }
            v = v.coerceIn(0, 255)
            ArgbImage.argb(v, v, v)
        }
        return ArgbImage(w, h, px)
    }

    private val box = NRect(0.3f, 0.3f, 0.6f, 0.7f)

    @Test
    fun plainEvenWallIsNotEvidenceOfDamp() {
        assertFalse(DampEvidence.keep(box, wall()))
    }

    @Test
    fun darkerStainIsKept() {
        assertTrue(DampEvidence.keep(box, wall(patch = Triple(box, 150, 0))))
    }

    @Test
    fun slightlyDarkerShadowBelowThresholdIsDropped() {
        // 190 against 200 is 95 %: a soft shadow, not a stain.
        assertFalse(DampEvidence.keep(box, wall(patch = Triple(box, 190, 0))))
    }

    @Test
    fun boxCoveringAlmostEverythingHasNoWallToCompare() {
        assertFalse(DampEvidence.keep(NRect(0f, 0f, 1f, 0.99f), wall(patch = Triple(NRect(0f, 0f, 1f, 1f), 120, 0))))
    }

    @Test
    fun filterKeepsCracksAndOnlyEvidencedDamp() {
        val img = wall(patch = Triple(box, 140, 0))
        val list = listOf(
            Detection(NRect(0.0f, 0.0f, 0.2f, 0.2f), DefectClass.POSSIBLE_DAMP, 0.95f, "m"),
            Detection(box, DefectClass.POSSIBLE_DAMP, 0.80f, "m"),
            Detection(NRect(0.7f, 0.1f, 0.8f, 0.9f), DefectClass.CRACK, 0.7f, "m"),
        )
        val kept = DampEvidence.filter(list, img)
        assertEquals(listOf(DefectClass.POSSIBLE_DAMP, DefectClass.CRACK), kept.map { it.cls })
        assertEquals(box, kept.first().box)
    }
}
