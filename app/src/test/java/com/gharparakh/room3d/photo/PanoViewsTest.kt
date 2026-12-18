package com.gharparakh.room3d.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class PanoViewsTest {
    @Test
    fun viewCentreLooksAlongItsYawAndPitch() {
        val v = PanoView(PI / 2, 0.0, PI / 3, 600)
        val (u, vv) = v.photoPoint(300.0, 300.0)
        assertEquals(0.75f, u, 1e-4f)   // 90 degrees right of the photo centre
        assertEquals(0.5f, vv, 1e-4f)
        val up = PanoView(0.0, PI / 4, PI / 3, 600).photoPoint(300.0, 300.0)
        assertEquals(0.25f, up.second, 1e-4f) // 45 degrees up
    }

    @Test
    fun topOfTheViewIsHigherInThePhoto() {
        val v = PanoView(0.0, 0.0, PI / 3, 600)
        assertTrue(v.photoPoint(300.0, 0.0).second < v.photoPoint(300.0, 599.0).second)
        assertTrue(v.photoPoint(599.0, 300.0).first > v.photoPoint(0.0, 300.0).first)
    }

    @Test
    fun theViewsCoverEveryDirectionOfThePhoto() {
        val views = PanoView.cover(size = 120)
        for (lat in -75..75 step 15) for (lon in -180 until 180 step 15) {
            val d = PanoGeometry.direction(((lon + 180) / 360.0).toFloat(), ((90 - lat) / 180.0).toFloat())
            val seen = views.any { v ->
                // Inside the view if the direction is within the half field of view of its centre in both axes (cosine test).
                val c = v.direction(60.0, 60.0)
                c[0] * d[0] + c[1] * d[1] + c[2] * d[2] > kotlin.math.cos(v.fovRad / 2)
            }
            assertTrue("lat $lat lon $lon not covered", seen)
        }
    }

    @Test
    fun theSameSpotSeenTwiceIsOneDefect() {
        val hit = PanoRoom.Hit(1.0, 1.2, 0.5, RoomSurface.WALL, 1)
        val near = hit.copy(x = 1.1)
        val far = hit.copy(z = 1.5)
        val merged = PanoMerge.merge(listOf(
            PanoDefect("crack", 0.7f, 0f, 0f, hit), PanoDefect("crack", 0.9f, 0f, 0f, near),
            PanoDefect("crack", 0.8f, 0f, 0f, far), PanoDefect("damp", 0.75f, 0f, 0f, hit),
        ))
        assertEquals(3, merged.size)
        assertEquals(0.9f, merged.first().score)
    }

    @Test
    fun dampIsNotJudgedOnTheFloor() {
        assertTrue(PanoMerge.allowed("crack", RoomSurface.FLOOR))
        assertTrue(!PanoMerge.allowed("damp", RoomSurface.FLOOR))
        assertTrue(PanoMerge.allowed("flaking", RoomSurface.CEILING))
    }
}
