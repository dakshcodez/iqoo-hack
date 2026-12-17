package com.gharparakh.inspect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanLayoutTest {

    @Test
    fun roomsTileThePlanWithoutGapsOrOverlaps() {
        for (n in 1..12) {
            val rects = PlanLayout.rooms(n)
            assertEquals(n, rects.size)
            val area = rects.sumOf { (it.w * it.h).toDouble() }
            assertEquals("area for $n rooms", 1.0, area, 1e-5)
            for (r in rects) assertTrue(r.x >= -1e-6 && r.y >= -1e-6 && r.right <= 1 + 1e-6 && r.bottom <= 1 + 1e-6)
            for (i in rects.indices) for (j in i + 1 until rects.size) {
                val a = rects[i]; val b = rects[j]
                val overlap = minOf(a.right, b.right) - maxOf(a.x, b.x) > 1e-5 && minOf(a.bottom, b.bottom) - maxOf(a.y, b.y) > 1e-5
                assertFalse("rooms $i and $j overlap for $n rooms", overlap)
            }
        }
    }

    @Test
    fun sixRoomsAreTwoRowsOfThree() {
        val rects = PlanLayout.rooms(6)
        assertEquals(3, PlanLayout.columns(6))
        assertEquals(2, PlanLayout.rows(6))
        assertEquals(PlanRect(2f / 3, 0.5f, 1f / 3, 0.5f), rects[5])
        assertEquals(3 * PlanLayout.CELL_ASPECT / 2, PlanLayout.aspect(6), 1e-6f)
    }

    @Test
    fun aShortLastRowIsStretched() {
        val rects = PlanLayout.rooms(5) // 3 + 2
        assertEquals(0.5f, rects[3].w, 1e-6f)
        assertEquals(0.5f, rects[4].x, 1e-6f)
    }

    @Test
    fun roomAtAndClamp() {
        val rects = PlanLayout.rooms(4)
        assertEquals(3, PlanLayout.roomAt(rects, 0.9f, 0.9f))
        assertNull(PlanLayout.roomAt(rects, 1.5f, 0.2f))
        val (x, y) = rects[0].clamp(-1f, 2f)
        assertTrue(rects[0].contains(x, y))
    }

    @Test
    fun pinsKeepPlacedPointsAndSpreadTheRestInsideTheirRoom() {
        val rects = PlanLayout.rooms(3)
        val findings = listOf(
            PlanLayout.PinInput(0, 0.1f, 0.2f),
            PlanLayout.PinInput(0, null, null),
            PlanLayout.PinInput(0, null, null),
            PlanLayout.PinInput(2, null, null),
            PlanLayout.PinInput(7, null, null), // no such room: left out
        )
        val pins = PlanLayout.pins(rects, findings)
        assertEquals(listOf(1, 2, 3, 4), pins.map { it.number })
        assertEquals(PlanLayout.Pin(1, 0.1f, 0.2f, placed = true), pins[0])
        assertFalse(pins[1].placed)
        assertTrue(pins.drop(1).zip(listOf(0, 0, 2)).all { (p, room) -> rects[room].contains(p.x, p.y) })
        // Two unplaced pins in one room do not sit on top of each other.
        assertTrue(pins[1].x != pins[2].x || pins[1].y != pins[2].y)
    }
}
