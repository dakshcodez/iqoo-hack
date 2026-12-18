package com.gharparakh.inspect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanProjectionTest {
    private fun proj(yaw: Float = 0f, pitch: Float = PlanProjection.DEFAULT_PITCH, zoom: Float = 1f) =
        PlanProjection(aspect = 1.95f, yaw = yaw, pitch = pitch, zoom = zoom, viewWidth = 1000f, viewHeight = 800f)

    @Test
    fun planCentreProjectsToTheViewCentreLine() {
        val c = proj().plan(0.5f, 0.5f)
        assertEquals(500f, c.x, 0.5f)
    }

    @Test
    fun higherPointsAppearHigherOnScreen() {
        val p = proj()
        assertTrue(p.plan(0.5f, 0.5f, 0.3f).y < p.plan(0.5f, 0.5f, 0f).y)
    }

    @Test
    fun farSideOfThePlanIsFartherAndHigher() {
        val p = proj()
        val near = p.plan(0.5f, 1f)
        val far = p.plan(0.5f, 0f)
        assertTrue(far.depth > near.depth)
        assertTrue(far.y < near.y)
    }

    @Test
    fun zoomScalesDistancesFromTheCentre() {
        val a = proj(zoom = 1f).plan(1f, 0.5f)
        val b = proj(zoom = 2f).plan(1f, 0.5f)
        assertEquals(2f * (a.x - 500f), b.x - 500f, 1f)
    }

    @Test
    fun aHalfTurnMirrorsThePlan() {
        val a = proj(yaw = 0f).plan(0.9f, 0.5f)
        val b = proj(yaw = Math.PI.toFloat()).plan(0.9f, 0.5f)
        assertEquals(500f - a.x, b.x - 500f, 1f)
    }

    @Test
    fun findingsGoOnTheSurfaceTheyWereFoundOn() {
        assertEquals(PinSurface.CEILING, PinPlacement.surfaceOf("DAMP_PATCH", "ceiling above the window"))
        assertEquals(PinSurface.WALL, PinPlacement.surfaceOf("CRACK", null))
        assertEquals(PinSurface.FLOOR, PinPlacement.surfaceOf("HOLLOW_TILE", null))
        assertEquals(PinSurface.FLOOR, PinPlacement.surfaceOf("CRACK", "floor tile near door"))
        assertEquals(PinSurface.WALL, PinPlacement.surfaceOf("OTHER", "दीवार"))
    }

    @Test
    fun aWallPinMovesToTheNearestWallAtMidHeight() {
        val room = PlanRect(0f, 0f, 0.5f, 0.5f)
        val a = PinPlacement.anchor(room, 0.05f, 0.3f, PinSurface.WALL)
        assertEquals(0.012f, a.x, 1e-4f)
        assertEquals(0.3f, a.y, 1e-4f)
        assertEquals(PinPlacement.WALL_HEIGHT / 2f, a.height, 1e-4f)
        assertEquals(PinPlacement.WALL_HEIGHT, PinPlacement.anchor(room, 0.2f, 0.2f, PinSurface.CEILING).height, 1e-4f)
        assertEquals(0f, PinPlacement.anchor(room, 0.2f, 0.2f, PinSurface.FLOOR).height, 1e-4f)
    }
}
