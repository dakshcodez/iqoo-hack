package com.gharparakh.ui.home

import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.Severity
import com.gharparakh.data.TagSource
import com.gharparakh.data.TileInspectionCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeDashboardTest {
    private val inspection = Inspection("i1", "Tower B, 1204", 1_000L, language = "en", appVersion = "t", deviceModel = "t")
    private val living = FlatRoom("r1", "i1", "LIV", "Living room", 0, tagSource = TagSource.QR)
    private val kitchen = FlatRoom("r2", "i1", "KIT", "Kitchen", 1)

    @Test
    fun emptyInspectionHasZeroProgressAndNoActivity() {
        val a = HomeDashboard.compute(inspection, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(0, a.progressPercent)
        assertEquals(0, a.roomsTotal)
        assertNull(a.focusRoomId)
        assertNull(a.lastActivityAt)
    }

    @Test
    fun countsFindingsPendingChecksAndPicksTheLeastDoneRoom() {
        val findings = listOf(
            Finding(id = "f1", inspectionId = "i1", roomId = "r1", type = FindingType.HOLLOW_TILE, source = FindingSource.TAP, severity = Severity.HIGH, createdAt = 5_000L),
            Finding(id = "f2", inspectionId = "i1", roomId = "r1", type = FindingType.CRACK, source = FindingSource.VISION, createdAt = 6_000L),
        )
        val tiles = listOf(
            TileInspectionCell("t1", "i1", "r1", 1, 2, 0, 0, "T1", verdict = "SOLID_BASELINE", sampleCount = 3, updatedAt = 7_000L),
            TileInspectionCell("t2", "i1", "r1", 1, 2, 0, 1, "T2", verdict = "UNCERTAIN", sampleCount = 2, updatedAt = 8_000L),
        )
        val promises = listOf(PromiseRequirement(id = "p1", inspectionId = "i1", roomId = "r2", roomName = "Kitchen", itemName = "Sink"))
        val fixtures = listOf(FixtureCommissionCheck(id = "x1", inspectionId = "i1", roomId = "r2", category = "PLUMBING", fixtureName = "Tap"))
        val a = HomeDashboard.compute(inspection, listOf(living, kitchen), findings, tiles, promises, fixtures)
        assertEquals(2, a.roomsTotal)
        assertEquals(2, a.findings)
        assertEquals(1, a.highSeverity)
        // One untested fixture, one promise awaiting manual verification, one uncertain tile.
        assertEquals(3, a.pendingChecks)
        assertEquals("r2", a.focusRoomId)
        assertEquals(8_000L, a.lastActivityAt)
    }
}
