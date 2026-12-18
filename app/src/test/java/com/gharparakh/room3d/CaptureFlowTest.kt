package com.gharparakh.room3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureFlowTest {

    /** A 4 m x 3 m room in ARCore world coordinates: floor at y = -1.4, corners on x and -z. */
    private val floorY = -1.4
    private val corners = listOf(Vec3(0.0, floorY, 0.0), Vec3(4.0, floorY, 0.0), Vec3(4.0, floorY, -3.0), Vec3(0.0, floorY, -3.0))

    private fun closed(): CaptureFlow = CaptureFlow().apply {
        corners.forEach { addCorner(it) }
        closeRoom()
    }

    @Test fun closingTheOutlineMovesToTheCeiling() {
        val f = closed()
        val s = f.state.value
        assertEquals(CaptureStep.CEILING, s.step)
        assertEquals(12.0, s.geometry!!.area, 1e-9)
        assertEquals(floorY, s.floorY, 1e-9)
        assertEquals(GeometrySource.AR, s.geometry!!.source)
    }

    @Test fun twoCornersAreNotARoom() {
        val f = CaptureFlow()
        f.addCorner(corners[0])
        f.addCorner(corners[1])
        f.closeRoom()
        assertEquals(CaptureStep.FLOOR, f.state.value.step)
        assertEquals(CaptureMessage.TOO_FEW, f.state.value.message)
    }

    @Test fun crossingWallsAreRefused() {
        val f = CaptureFlow()
        listOf(corners[0], corners[2], corners[1], corners[3]).forEach { f.addCorner(it) }
        f.closeRoom()
        assertEquals(CaptureMessage.CROSSING, f.state.value.message)
        f.undoCorner()
        assertEquals(3, f.state.value.worldCorners.size)
    }

    @Test fun ceilingFromARayAtTheTopOfAWall() {
        val f = closed()
        // Camera at the room centre, 1.5 m above the floor, looking at the far wall (world x = 4) and up.
        val eye = Vec3(2.0, floorY + 1.5, -1.5)
        f.ceilingRay(eye, Vec3(2.0, 1.2, 0.0))
        val s = f.state.value
        assertTrue(s.ceilingSet)
        assertEquals(2.7, s.geometry!!.ceilingHeight, 1e-9)
        f.toPins()
        assertEquals(CaptureStep.PINS, f.state.value.step)
    }

    @Test fun theFlowWaitsForAMeasuredCeiling() {
        val f = closed()
        f.toPins()
        assertEquals(CaptureStep.CEILING, f.state.value.step)
        assertFalse(f.typeCeiling(9.0))
        assertEquals(CaptureMessage.CEILING_RANGE, f.state.value.message)
        assertTrue(f.typeCeiling(3.05))
        f.toPins()
        assertEquals(CaptureStep.PINS, f.state.value.step)
    }

    @Test fun ceilingPlaneHeightIsAboveTheFloor() {
        val f = closed()
        f.ceilingPlane(floorY + 2.85)
        assertEquals(2.85, f.state.value.geometry!!.ceilingHeight, 1e-9)
    }

    @Test fun aWallTapPinsTheSelectedFinding() {
        val f = closed()
        f.typeCeiling(2.8)
        f.toPins()
        // Nothing selected: nothing happens.
        f.pinRay(Vec3(2.0, floorY + 1.5, -1.5), Vec3(1.0, 0.0, 0.0))
        assertTrue(f.state.value.geometry!!.pins.isEmpty())

        f.selectFinding("f1")
        f.pinRay(Vec3(2.0, floorY + 1.5, -1.5), Vec3(1.0, 0.0, 0.0))
        val pin = f.state.value.geometry!!.pins.single()
        assertEquals("f1", pin.findingId)
        assertEquals(1.5, pin.height, 1e-9)
        assertEquals(pin.wall, f.state.value.lastPinWall)
        // Its world position is where the ray met the wall.
        val world = f.toWorld(f.state.value, f.state.value.geometry!!.pinPosition(pin)!!)!!
        assertEquals(4.0, world.x, 1e-9)
        assertEquals(floorY + 1.5, world.y, 1e-9)
        assertEquals(-1.5, world.z, 1e-9)
    }

    @Test fun aTapAtTheCeilingIsNotAPin() {
        val f = closed()
        f.typeCeiling(2.8)
        f.toPins()
        f.selectFinding("f1")
        f.pinRay(Vec3(2.0, floorY + 1.5, -1.5), Vec3(0.0, 1.0, 0.0))
        assertEquals(CaptureMessage.NO_WALL_HIT, f.state.value.message)
        assertNull(f.state.value.lastPinWall)
    }
}
