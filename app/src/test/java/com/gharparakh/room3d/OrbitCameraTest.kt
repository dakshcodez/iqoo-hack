package com.gharparakh.room3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbitCameraTest {

    private val cam = OrbitCamera(target = Vec3(2.0, 1.5, 1.4), yaw = 0.3, pitch = 0.5, distance = 8.0)

    @Test fun targetProjectsToTheCentre() {
        val p = cam.project(cam.target, 1000f, 800f)!!
        assertEquals(500f, p.x, 1e-3f)
        assertEquals(400f, p.y, 1e-3f)
        assertEquals(8.0, p.depth, 1e-9)
    }

    @Test fun upIsUpOnScreen() {
        val above = cam.project(cam.target + Vec3(0.0, 0.0, 1.0), 1000f, 800f)!!
        assertTrue(above.y < 400f)
    }

    @Test fun pointsBehindTheCameraAreDropped() {
        val behind = cam.eye + (cam.eye - cam.target)
        assertNull(cam.project(behind, 1000f, 800f))
    }

    @Test fun pitchAndZoomStayInRange() {
        val top = cam.orbit(0.0, 10.0)
        assertEquals(OrbitCamera.MAX_PITCH, top.pitch, 1e-9)
        val low = cam.orbit(0.0, -10.0)
        assertEquals(OrbitCamera.MIN_PITCH, low.pitch, 1e-9)
        assertEquals(2.0, cam.zoom(100.0, 2.0, 30.0).distance, 1e-9)
        assertEquals(30.0, cam.zoom(0.01, 2.0, 30.0).distance, 1e-9)
    }

    @Test fun framingKeepsEveryCornerOnScreen() {
        val g = RoomGeometry.rectangle(6.0, 4.0, 3.0)
        val c = OrbitCamera.framing(g)
        for (corner in g.corners) for (z in listOf(0.0, g.ceilingHeight)) {
            val p = c.project(Vec3(corner.x, corner.y, z), 1080f, 1080f)!!
            assertTrue(p.x in 0f..1080f && p.y in 0f..1080f)
        }
    }
}
