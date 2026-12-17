package com.gharparakh.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayMappingTest {
    private fun assertRect(expected: NRect, actual: NRect) {
        assertEquals(expected.left, actual.left, 1e-3f)
        assertEquals(expected.top, actual.top, 1e-3f)
        assertEquals(expected.right, actual.right, 1e-3f)
        assertEquals(expected.bottom, actual.bottom, 1e-3f)
    }

    @Test
    fun sameAspectScalesOnly() {
        // 720x960 portrait frame shown in a 360x480 view: half size, no crop.
        val r = OverlayMapping.toView(NRect(0.25f, 0.5f, 0.75f, 1f), 720, 960, 360f, 480f)
        assertRect(NRect(90f, 240f, 270f, 480f), r)
    }

    @Test
    fun tallerViewCropsTheSidesOfTheFrame() {
        // 3:4 frame in a 1080x1920 view: scale = max(1080/720, 1920/960) = 2, frame is 1440 wide,
        // so 180 px are cropped on each side.
        val full = OverlayMapping.toView(NRect(0f, 0f, 1f, 1f), 720, 960, 1080f, 1920f)
        assertRect(NRect(-180f, 0f, 1260f, 1920f), full)
        val centre = OverlayMapping.toView(NRect(0.5f, 0.5f, 0.5f, 0.5f), 720, 960, 1080f, 1920f)
        assertEquals(540f, centre.left, 1e-3f)
        assertEquals(960f, centre.top, 1e-3f)
    }

    @Test
    fun boxesInTheCroppedMarginAreHiddenAndOthersClipped() {
        val left = OverlayMapping.toView(NRect(0f, 0.2f, 0.1f, 0.4f), 720, 960, 1080f, 1920f)
        assertNull(OverlayMapping.clipToView(left, 1080f, 1920f)) // x from -180 to -36: off screen
        val straddling = OverlayMapping.toView(NRect(0f, 0.2f, 0.5f, 0.4f), 720, 960, 1080f, 1920f)
        assertRect(NRect(0f, 384f, 540f, 768f), OverlayMapping.clipToView(straddling, 1080f, 1920f)!!)
    }

    @Test
    fun percentRoundsAndClamps() {
        assertEquals(87, OverlayMapping.percent(0.866f))
        assertEquals(100, OverlayMapping.percent(1.2f))
        assertEquals(0, OverlayMapping.percent(-0.1f))
    }
}
