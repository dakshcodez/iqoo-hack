package com.gharparakh.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val LOG_TAG = "GharParakh"

/** Thermal levels we act on. Mapped from PowerManager.THERMAL_STATUS_*. */
enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL }

/**
 * Device-wide measurements. Every number shown in the app or pitch comes from here,
 * so it is measured, not estimated (CLAUDE.md rule 1).
 */
class Telemetry(private val context: Context) {

    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val activityManager = context.getSystemService(ActivityManager::class.java)

    private val _thermal = MutableStateFlow(ThermalLevel.NONE)
    val thermal: StateFlow<ThermalLevel> = _thermal.asStateFlow()

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        val level = status.toThermalLevel()
        if (level != _thermal.value) Log.i(LOG_TAG, "thermal status -> $level")
        _thermal.value = level
    }

    fun start() {
        _thermal.value = powerManager.currentThermalStatus.toThermalLevel()
        powerManager.addThermalStatusListener(context.mainExecutor, thermalListener)
    }

    fun stop() = powerManager.removeThermalStatusListener(thermalListener)

    /** Battery temperature in °C from the sticky battery intent, or null if unavailable. */
    fun batteryTemperatureC(): Float? {
        val intent: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (tenths == Int.MIN_VALUE) null else tenths / 10f
    }

    fun batteryPercent(): Int? {
        val bm = context.getSystemService(BatteryManager::class.java)
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
    }

    /** Thermal headroom forecast (API 30+). 1.0 means throttling is imminent. Null when unsupported. */
    fun thermalHeadroom(forecastSeconds: Int = 10): Float? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return null
        return powerManager.getThermalHeadroom(forecastSeconds).takeUnless { it.isNaN() }
    }

    /** Java heap in use by this process, in MB. Native model memory is not included. */
    fun appHeapMb(): Float {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
    }

    fun availableSystemMemoryMb(): Long {
        val info = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        return info.availMem / (1024 * 1024)
    }

    private fun Int.toThermalLevel(): ThermalLevel = when (this) {
        PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NONE
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
        else -> ThermalLevel.CRITICAL
    }
}

/** Frames per second over a sliding one-second window. Call [tick] once per processed frame. */
class FpsCounter {
    private val stamps = ArrayDeque<Long>()

    @Synchronized
    fun tick(nowMs: Long = SystemClock.elapsedRealtime()): Int {
        stamps.addLast(nowMs)
        while (stamps.isNotEmpty() && nowMs - stamps.first() > 1000) stamps.removeFirst()
        return stamps.size
    }
}

/** Times a block and keeps a running average, for model latency. */
class LatencyTracker(private val name: String) {
    private var count = 0
    private var totalMs = 0.0
    var lastMs: Double = 0.0
        private set
    val averageMs: Double get() = if (count == 0) 0.0 else totalMs / count

    @Synchronized
    fun <T> measure(block: () -> T): T {
        val start = SystemClock.elapsedRealtimeNanos()
        try {
            return block()
        } finally {
            lastMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
            totalMs += lastMs
            count++
            if (count % 100 == 0) Log.d(LOG_TAG, "$name latency avg=%.1fms last=%.1fms".format(averageMs, lastMs))
        }
    }

    /**
     * Records a latency measured elsewhere (an event that ends on another thread, such as speech
     * recognition) and logs it, with [detail] for context. For rare events, so every one is logged.
     */
    @Synchronized
    fun record(ms: Double, detail: String = "") {
        lastMs = ms
        totalMs += ms
        count++
        Log.i(LOG_TAG, "$name latency %.1fms avg=%.1fms n=$count $detail".format(ms, averageMs).trim())
    }
}
