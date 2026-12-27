package com.gharparakh.telemetry

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One telemetry sample. Metrics only: never audio, images or transcripts (ARCHITECTURE.md 10). */
data class TelemetrySample(
    val elapsedMs: Long,
    val screen: String,
    val fps: Double?,
    val modelMs: Double?,
    val sceneMs: Double?,
    val backend: String,
    val heapMb: Float,
    val availMemMb: Long,
    val batteryC: Float?,
    val batteryPct: Int?,
    val thermal: ThermalLevel,
    val headroom: Float?,
    val visionRate: VisionRate,
)

/** Formats samples as CSV. Pure, so the format is unit-tested. */
object TelemetryCsv {
    const val HEADER = "elapsed_ms,screen,fps,model_ms,scene_ms,backend,heap_mb,avail_mem_mb,battery_c,battery_pct,thermal,headroom,vision_rate"

    fun row(s: TelemetrySample): String = listOf(
        s.elapsedMs.toString(), s.screen, num(s.fps), num(s.modelMs), num(s.sceneMs), s.backend,
        "%.1f".format(Locale.US, s.heapMb), s.availMemMb.toString(), s.batteryC?.let { "%.1f".format(Locale.US, it) } ?: "",
        s.batteryPct?.toString() ?: "", s.thermal.name, s.headroom?.let { "%.3f".format(Locale.US, it) } ?: "", s.visionRate.name,
    ).joinToString(",")

    private fun num(x: Double?) = x?.let { "%.1f".format(Locale.US, it) } ?: ""
}

/**
 * Appends one CSV row per sample to files/telemetry/ on external app storage, so a soak run can be
 * pulled with adb and its numbers quoted in docs/validation.md. One file per screen session.
 */
class TelemetryLog(context: Context, screen: String) {
    val file: File = File(
        context.getExternalFilesDir("telemetry") ?: File(context.filesDir, "telemetry"),
        "${screen}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.csv",
    ).also { it.parentFile?.mkdirs() }

    init {
        runCatching { file.writeText(TelemetryCsv.HEADER + "\n") }.onFailure { Log.w(LOG_TAG, "telemetry log not created", it) }
    }

    fun append(sample: TelemetrySample) {
        try {
            file.appendText(TelemetryCsv.row(sample) + "\n")
        } catch (_: Exception) {}
    }
}
