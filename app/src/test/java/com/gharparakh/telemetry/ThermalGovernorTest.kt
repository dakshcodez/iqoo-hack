package com.gharparakh.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalGovernorTest {
    @Test
    fun followsTheArchitectureTable() {
        assertEquals(VisionRate.FULL, ThermalGovernor.decide(ThermalLevel.NONE, 30f).rate)
        assertEquals(VisionRate.FULL, ThermalGovernor.decide(ThermalLevel.LIGHT, 30f).rate)
        assertEquals(VisionRate.HALF, ThermalGovernor.decide(ThermalLevel.MODERATE, 30f).rate)
        assertEquals(VisionRate.PAUSED, ThermalGovernor.decide(ThermalLevel.SEVERE, 30f).rate)
        assertEquals(VisionRate.PAUSED, ThermalGovernor.decide(ThermalLevel.CRITICAL, null).rate)
    }

    @Test
    fun hotBatteryOverridesAQuietThermalStatus() {
        val half = ThermalGovernor.decide(ThermalLevel.NONE, 44f)
        assertEquals(VisionRate.HALF, half.rate)
        assertTrue(half.reason.startsWith("battery"))
        assertEquals(VisionRate.PAUSED, ThermalGovernor.decide(ThermalLevel.LIGHT, 48f).rate)
        // The stricter signal wins, never the looser one.
        assertEquals(VisionRate.PAUSED, ThermalGovernor.decide(ThermalLevel.SEVERE, 44f).rate)
    }

    @Test
    fun batteryStepsBackOnlyWellBelowTheThreshold() {
        // From full: 42.9 stays full, 43.0 halves.
        assertEquals(VisionRate.FULL, ThermalGovernor.decide(ThermalLevel.NONE, 42.9f, VisionRate.FULL).rate)
        assertEquals(VisionRate.HALF, ThermalGovernor.decide(ThermalLevel.NONE, 43.0f, VisionRate.FULL).rate)
        // Once halved, 42.9 stays halved; it takes below 42.0 to go back to full.
        assertEquals(VisionRate.HALF, ThermalGovernor.decide(ThermalLevel.NONE, 42.9f, VisionRate.HALF).rate)
        assertEquals(VisionRate.FULL, ThermalGovernor.decide(ThermalLevel.NONE, 41.9f, VisionRate.HALF).rate)
        // Once paused, 46.5 stays paused and 45.5 steps down to half, not to full.
        assertEquals(VisionRate.PAUSED, ThermalGovernor.decide(ThermalLevel.NONE, 46.5f, VisionRate.PAUSED).rate)
        assertEquals(VisionRate.HALF, ThermalGovernor.decide(ThermalLevel.NONE, 45.5f, VisionRate.PAUSED).rate)
    }

    @Test
    fun halfRateDoublesTheMeasuredFrameTime() {
        assertEquals(0L, ThermalGovernor.minIntervalMs(VisionRate.FULL, 30.0))
        assertEquals(200L, ThermalGovernor.minIntervalMs(VisionRate.HALF, 100.0))
        assertEquals(ThermalGovernor.MIN_HALF_INTERVAL_MS, ThermalGovernor.minIntervalMs(VisionRate.HALF, 10.0))
        assertTrue(ThermalGovernor.minIntervalMs(VisionRate.PAUSED, 30.0) > 1_000_000_000L)
    }

    @Test
    fun csvRowMatchesHeader() {
        val row = TelemetryCsv.row(
            TelemetrySample(1000, "livescan", 30.0, 45.25, null, "CPU", 120.5f, 3000, 36.4f, 80, ThermalLevel.NONE, 0.42f, VisionRate.FULL)
        )
        assertEquals(TelemetryCsv.HEADER.split(",").size, row.split(",").size)
        assertEquals("1000,livescan,30.0,45.3,,CPU,120.5,3000,36.4,80,NONE,0.420,FULL", row)
    }
}
