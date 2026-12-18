package com.gharparakh.room3d.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoRoomTapsTest {
    private val camH = 1.45
    private fun p(x: Double, y: Double, z: Double) = PanoGeometry.toPhoto(x, y, z, camH)

    @Test
    fun theStepsBuildTheKnownRoom() {
        val room = listOf(-1.2 to -0.9, 2.0 to -0.9, 2.0 to 1.7, -1.2 to 1.7)
        var t = PhotoRoomTaps()
        listOf(p(0.4, 2.1, 1.7), p(0.4, 0.0, 1.7), p(2.0, 0.0, 0.5), p(2.0, 2.85, 0.5)).forEach { t = t.tap(it.first, it.second) }
        assertEquals(PhotoRoomTaps.Step.CORNERS, t.step)
        // Two corners at the floor line, two at the ceiling line (furniture hides the floor there).
        t = t.tap(p(-1.2, 0.0, -0.9)).tap(p(2.0, 2.85, -0.9)).tap(p(2.0, 0.0, 1.7)).tap(p(-1.2, 2.85, 1.7))
        val r = t.build().getOrThrow()
        assertEquals(2.85, r.ceilingHeight, 1e-4)
        assertEquals(camH, r.cameraHeight, 1e-4)
        assertEquals(3.2 * 2.6, r.area, 1e-3)
    }

    @Test
    fun undoGoesBackOneTap() {
        val t = PhotoRoomTaps().tap(0.5f, 0.3f).tap(0.5f, 0.7f)
        assertEquals(PhotoRoomTaps.Step.REF_BOTTOM, t.undo().step)
    }

    @Test
    fun cornersThatDoNotSurroundTheCameraAreRefused() {
        var t = PhotoRoomTaps.SAMPLE.copy(corners = PhotoRoomTaps.SAMPLE.corners.take(2) + PhotoRoomTaps.SAMPLE.corners.take(1))
        assertTrue(t.build().isFailure)
    }

    @Test
    fun theSampleTapsGiveAPlausibleBathroom() {
        val r = PhotoRoomTaps.SAMPLE.build().getOrThrow()
        assertTrue(r.ceilingHeight in 2.4..3.2)
        assertTrue(r.area in 2.0..8.0)
    }

    private fun PhotoRoomTaps.tap(p: Pair<Float, Float>) = tap(p.first, p.second)
}
