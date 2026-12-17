package com.gharparakh.audit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AuditFormatTest {

    @Test
    fun rateFromTimestamps() {
        // 501 events 2 ms apart span exactly 1 s: 500 intervals per second.
        assertEquals(500.0, AuditFormat.rateHz(501, 0L, 1_000_000_000L)!!, 1e-9)
        assertNull(AuditFormat.rateHz(1, 0L, 10L))
        assertNull(AuditFormat.rateHz(5, 10L, 10L))
    }

    @Test
    fun dbfsOfFullScaleSineIsAboutMinus3() {
        val s = ShortArray(48_000) { (32767 * sin(2 * PI * 1000 * it / 48_000.0)).toInt().toShort() }
        assertEquals(-3.01, AuditFormat.rmsDbfs(s)!!, 0.02)
        assertEquals(0.0, AuditFormat.peakDbfs(s)!!, 0.01)
    }

    @Test
    fun dbfsOfSilenceAndRange() {
        val s = ShortArray(100)
        assertEquals(Double.NEGATIVE_INFINITY, AuditFormat.rmsDbfs(s)!!, 0.0)
        assertEquals("-inf", AuditFormat.num(AuditFormat.rmsDbfs(s)))
        assertNull(AuditFormat.rmsDbfs(s, 50, 50))
        // A constant -6 dBFS signal only in the range read.
        val half = ShortArray(10) { if (it >= 5) 16384 else 0 }
        assertEquals(-6.02, AuditFormat.rmsDbfs(half, 5, 10)!!, 0.01)
    }

    @Test
    fun medianOddEvenEmpty() {
        assertEquals(2.0, AuditFormat.median(listOf(3.0, 1.0, 2.0))!!, 0.0)
        assertEquals(2.5, AuditFormat.median(listOf(4.0, 1.0, 2.0, 3.0))!!, 0.0)
        assertNull(AuditFormat.median(emptyList()))
    }

    @Test
    fun numberFormatIgnoresLocale() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("1.50", AuditFormat.num(1.5, 2))
            assertEquals("n/a", AuditFormat.num(null))
            assertEquals("n/a", AuditFormat.num(Double.NaN))
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    @Test
    fun fileName() {
        assertEquals("audit-i2407-20261217-101500", AuditFormat.fileBaseName("I2407", "20261217-101500"))
        assertEquals("audit-sm-e346b-x", AuditFormat.fileBaseName("SM-E346B", "x"))
        assertEquals("audit-sdk-gphone64-x86-64-t", AuditFormat.fileBaseName("sdk_gphone64_x86_64", "t"))
        assertEquals("audit-phone-t", AuditFormat.fileBaseName("  ", "t"))
    }

    private val sample = AuditReport(
        app = "GharParakh 0.1.0 (debug)",
        device = "vivo I2407",
        startedAt = "2026-12-17T10:15:00+05:30",
        durationMs = 26_000,
        sections = listOf(
            AuditSection("device", "Device", listOf(AuditItem("model", "I2407"), AuditItem("odd", "a|b\nc", "note"))),
            AuditSection("nfc", "NFC", emptyList(), error = "SecurityException: no"),
        ),
    )

    @Test
    fun markdownHasSectionsTablesAndEscapes() {
        val md = AuditFormat.toMarkdown(sample)
        assertTrue(md.startsWith("# Device audit: vivo I2407\n"))
        assertTrue(md.contains("## Device\n"))
        assertTrue(md.contains("| model | I2407 |  |"))
        assertTrue(md.contains("| odd | a\\|b<br>c | note |"))
        assertTrue(md.contains("## NFC\n"))
        assertTrue(md.contains("**Stopped early:** SecurityException: no"))
        assertTrue(md.contains("_No values._"))
    }

    @Test
    fun jsonRoundTrips() {
        val json = AuditFormat.toJson(sample)
        assertTrue(json.contains("\"schema\": 1"))
        assertEquals(sample, AuditFormat.fromJson(json))
    }
}
