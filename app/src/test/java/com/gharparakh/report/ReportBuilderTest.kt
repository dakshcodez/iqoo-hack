package com.gharparakh.report

import com.gharparakh.data.FindingType
import com.gharparakh.report.ReportFixtures.photoSha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportBuilderTest {

    private val report = ReportJsonFormat.decodeFromString(ReportJson.serializer(), ReportFixtures.reportBytes().decodeToString())

    @Test
    fun mapsInspectionToSchema() {
        assertEquals(REPORT_SCHEMA, report.schema)
        assertEquals("2025-12-18T01:03:20+05:30", report.startedAt)
        assertEquals(listOf("qr", "manual"), report.rooms.map { it.tag })

        val f = report.findings.single()
        assertEquals("BR2", f.room)
        assertEquals("hollow_tile", f.type)
        assertEquals("tap", f.source)
        assertEquals("medium", f.severity)
        assertEquals(0.82f, f.confidence)
        assertEquals(PlanPoint(0.31f, 0.64f), f.plan)
        assertEquals("tap-rule-1", f.model)
        assertEquals(ReportMedia("photo", "media/$photoSha.jpg", photoSha), f.media.single())
        assertEquals(ReportMeasurement("crack_width", 1.4, "mm", 1.0, 1.9, "aruco-v1"), f.measurements.single())
        assertEquals(listOf(ReportModel("tap-rule", "1")), report.models)
    }

    @Test
    fun omitsNullFieldsAndKeepsDisclaimer() {
        val text = ReportFixtures.reportBytes().decodeToString()
        assertTrue(text.contains("\"disclaimer\""))
        assertTrue(!text.contains("\"summary\""))
        assertNull(report.summary)
    }

    @Test
    fun recordsTheOriginalTypeOnlyWhenTheUserChangedIt() {
        assertNull(report.findings.single().originalType)
        assertTrue(!ReportFixtures.reportBytes().decodeToString().contains("originalType"))

        val snap = ReportFixtures.snapshot()
        val corrected = snap.copy(
            findings = snap.findings.map { it.copy(finding = it.finding.copy(type = FindingType.CRACK, originalType = FindingType.HOLLOW_TILE)) },
        )
        val built = ReportBuilder.build(
            corrected, ReportApp("com.gharparakh", "0.1.0", 1), ReportDevice("vivo", "I2407", "16", 36), "d",
            endedAtMs = 1_766_000_900_000, zone = ReportFixtures.zone,
        )
        val f = built.findings.single()
        assertEquals("crack", f.type)
        assertEquals("hollow_tile", f.originalType)
        // The model and its confidence stay, so the reader sees the model's own call next to the user's.
        assertEquals("tap-rule-1", f.model)
        assertEquals(0.82f, f.confidence)
    }

    @Test
    fun tamperChangesExactlyOneCharacter() {
        val bytes = ReportFixtures.reportBytes()
        val edit = Tamper.changeOneCharacter(bytes)!!
        assertEquals("flatLabel", edit.field)
        assertEquals('T', edit.before)
        assertEquals('U', edit.after)
        assertEquals(bytes.size, edit.reportBytes.size)
        assertEquals(1, bytes.indices.count { bytes[it] != edit.reportBytes[it] })
    }
}
