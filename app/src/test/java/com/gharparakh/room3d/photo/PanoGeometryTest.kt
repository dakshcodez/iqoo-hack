package com.gharparakh.room3d.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Round trip: a known 3.2 m x 2.6 m room, 2.85 m high, camera 1.45 m up and off centre. We compute
 * where its corners and a 2.1 m door appear in the 360 photo, tap those points, and must get the
 * room back.
 */
class PanoGeometryTest {
    private val camH = 1.45
    private val ceil = 2.85
    // Floor outline around a camera at (0, 0), metres.
    private val room = listOf(-1.2 to -0.9, 2.0 to -0.9, 2.0 to 1.7, -1.2 to 1.7)

    private fun photo(x: Double, y: Double, z: Double) = PanoGeometry.toPhoto(x, y, z, camH)

    @Test
    fun cameraHeightFromADoor() {
        // A 2.1 m door on the far wall at x = 0.4.
        val (_, top) = photo(0.4, 2.1, 1.7)
        val (_, bottom) = photo(0.4, 0.0, 1.7)
        assertEquals(camH, PanoGeometry.cameraHeight(2.1, top, bottom), 1e-5)
    }

    @Test
    fun ceilingFromAFloorCornerAndTheCeilingAboveIt() {
        val (_, fv) = photo(2.0, 0.0, 1.7)
        val (_, cv) = photo(2.0, ceil, 1.7)
        assertEquals(ceil, PanoGeometry.ceilingHeight(camH, fv, cv), 1e-5)
    }

    @Test
    fun cornersFromFloorTapsAndFromCeilingTapsGiveTheSameRoom() {
        val fromFloor = room.map { (x, z) -> val (u, v) = photo(x, 0.0, z); PanoGeometry.floorPoint(camH, u, v) }
        val fromCeiling = room.map { (x, z) -> val (u, v) = photo(x, ceil, z); PanoGeometry.pointBelowCeiling(camH, ceil, u, v) }
        for (i in room.indices) {
            assertEquals(room[i].first, fromFloor[i].first, 1e-5); assertEquals(room[i].second, fromFloor[i].second, 1e-5)
            assertEquals(room[i].first, fromCeiling[i].first, 1e-5); assertEquals(room[i].second, fromCeiling[i].second, 1e-5)
        }
        assertEquals(3.2 * 2.6, PanoGeometry.area(fromFloor), 1e-4)
        assertEquals(2 * (3.2 + 2.6), PanoGeometry.perimeter(fromFloor), 1e-4)
    }

    @Test
    fun aDefectSeenInThePhotoLandsOnTheRightSurface() {
        val r = PanoRoom(room, ceil, camH)
        val crack = photo(2.0, 1.2, 0.3)          // on the right wall (index 1)
        val damp = photo(0.5, ceil, 0.5)          // on the ceiling
        val tile = photo(-0.5, 0.0, 1.0)          // on the floor
        val h1 = assertNotNull(r.cast(crack.first, crack.second)).let { r.cast(crack.first, crack.second)!! }
        assertEquals(RoomSurface.WALL, h1.surface); assertEquals(1, h1.wall)
        assertEquals(2.0, h1.x, 1e-5); assertEquals(1.2, h1.y, 1e-5); assertEquals(0.3, h1.z, 1e-5)
        assertEquals(RoomSurface.CEILING, r.cast(damp.first, damp.second)!!.surface)
        val h3 = r.cast(tile.first, tile.second)!!
        assertEquals(RoomSurface.FLOOR, h3.surface); assertEquals(-0.5, h3.x, 1e-5); assertEquals(1.0, h3.z, 1e-5)
    }

    @Test
    fun aTapErrorOfOnePixelOnA4kPhotoMovesACornerByCentimetres() {
        val (u, v) = photo(2.0, 0.0, 1.7)
        val exact = PanoGeometry.floorPoint(camH, u, v)
        val off = PanoGeometry.floorPoint(camH, u, v + 1f / 2048f)
        val err = kotlin.math.hypot(exact.first - off.first, exact.second - off.second)
        assert(err < 0.03) { "1 px moved the corner by $err m" }
    }
}
