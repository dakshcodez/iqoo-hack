package com.gharparakh.report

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
