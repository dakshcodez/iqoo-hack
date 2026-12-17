package com.gharparakh.telemetry

import kotlin.math.ceil
import kotlin.math.max

/** How fast vision may run. Audio and sensors are never throttled: they are cheap and the tap test depends on them. */
enum class VisionRate { FULL, HALF, PAUSED }

/** One back-off decision, with the reason that caused it (logged and shown). */
data class BackoffDecision(val rate: VisionRate, val reason: String)

/**
 * Thermal back-off for Live Scan (ARCHITECTURE.md 5.7): none or light → full vision rate,
 * moderate → half rate, severe or worse → pause vision.
 *
 * The battery is a second, slower signal, because some phones report THERMAL_STATUS_NONE until
 * they are already hot. The battery thresholds are a cautious guess, UNVERIFIED on the iQOO Z10.
 */
object ThermalGovernor {
    const val BATTERY_HALF_C = 43f
    const val BATTERY_PAUSE_C = 47f
    /** Never analyse faster than this when halved, even if the full rate was very high. */
    const val MIN_HALF_INTERVAL_MS = 66L
    const val PAUSED_INTERVAL_MS = Long.MAX_VALUE / 4

    fun decide(level: ThermalLevel, batteryC: Float?): BackoffDecision {
        val byStatus = when (level) {
            ThermalLevel.NONE, ThermalLevel.LIGHT -> VisionRate.FULL
            ThermalLevel.MODERATE -> VisionRate.HALF
            ThermalLevel.SEVERE, ThermalLevel.CRITICAL -> VisionRate.PAUSED
        }
        val byBattery = when {
            batteryC == null -> VisionRate.FULL
            batteryC >= BATTERY_PAUSE_C -> VisionRate.PAUSED
            batteryC >= BATTERY_HALF_C -> VisionRate.HALF
            else -> VisionRate.FULL
        }
        return if (byBattery.ordinal > byStatus.ordinal) {
            BackoffDecision(byBattery, "battery %.1f°C".format(batteryC))
        } else {
            BackoffDecision(byStatus, "thermal $level")
        }
    }

    /**
     * Minimum time between analysed frames for [rate]. HALF doubles the frame time measured
     * while running at full rate ([fullFrameMs]), so it halves fps on any phone.
     */
    fun minIntervalMs(rate: VisionRate, fullFrameMs: Double?): Long = when (rate) {
        VisionRate.FULL -> 0
        VisionRate.HALF -> max(MIN_HALF_INTERVAL_MS, ceil(2 * (fullFrameMs ?: 33.0)).toLong())
        VisionRate.PAUSED -> PAUSED_INTERVAL_MS
    }
}
