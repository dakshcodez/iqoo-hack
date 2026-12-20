package com.gharparakh.audit

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.log10
import kotlin.math.sqrt

/** The sections the audit runs, in order. [id] is the stable key used in the JSON. */
enum class AuditSectionId(val id: String, val title: String) {
    DEVICE("device", "Device"),
    CAMERA("camera", "Camera"),
    SENSORS("sensors", "Sensors"),
    AUDIO("audio", "Audio"),
    HAPTICS("haptics", "Haptics"),
    NFC("nfc", "NFC"),
    CONNECTIVITY("connectivity", "Connectivity and location"),
    KEYSTORE("keystore", "Biometric and Keystore"),
    ML("ml", "ML"),
    THERMAL("thermal", "Thermal"),
}

/**
 * One measured or read value. [key] is a technical name (an API field or a measurement), kept in
 * English in the UI as well, because the file is compared across phones and pasted into docs.
 */
@Serializable
data class AuditItem(val key: String, val value: String, val note: String? = null)

@Serializable
data class AuditSection(
    val id: String,
    val title: String,
    val items: List<AuditItem>,
    /** Set when the section stopped early; [items] holds whatever was measured before that. */
    val error: String? = null,
)

@Serializable
data class AuditReport(
    val schema: Int = 1,
    val app: String,
    val device: String,
    /** Local time the audit started, ISO-8601 with offset. */
    val startedAt: String,
    val durationMs: Long,
    val sections: List<AuditSection>,
)

/** Pure helpers for the audit: measurement maths and the JSON and Markdown writers. Tested on the JVM. */
object AuditFormat {

    val json = Json { prettyPrint = true; encodeDefaults = true }

    fun toJson(report: AuditReport): String = json.encodeToString(AuditReport.serializer(), report)

    fun fromJson(text: String): AuditReport = json.decodeFromString(AuditReport.serializer(), text)

    /**
     * Event rate in Hz from sensor event timestamps (nanoseconds): intervals over elapsed time,
     * so the rate does not depend on when listening started. Null with fewer than two events.
     */
    fun rateHz(eventCount: Int, firstTimestampNs: Long, lastTimestampNs: Long): Double? {
        if (eventCount < 2 || lastTimestampNs <= firstTimestampNs) return null
        return (eventCount - 1) * 1e9 / (lastTimestampNs - firstTimestampNs)
    }

    /** RMS level of 16-bit PCM in dBFS, where a full-scale sine is about -3 dBFS. Null for no samples; digital silence is -inf. */
    fun rmsDbfs(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double? {
        if (to <= from) return null
        var sum = 0.0
        for (i in from until to) {
            val s = samples[i] / 32768.0
            sum += s * s
        }
        val rms = sqrt(sum / (to - from))
        return 20 * log10(rms)
    }

    /** Peak level of 16-bit PCM in dBFS. */
    fun peakDbfs(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double? {
        if (to <= from) return null
        var peak = 0
        for (i in from until to) peak = maxOf(peak, kotlin.math.abs(samples[i].toInt()))
        return 20 * log10(peak / 32768.0)
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
    }

    /** Formats a number with [decimals] places, using '.' whatever the phone's locale, so files compare across phones. */
    fun num(value: Double?, decimals: Int = 1): String = when {
        value == null -> "n/a"
        value.isNaN() -> "n/a"
        value.isInfinite() -> if (value < 0) "-inf" else "inf"
        else -> String.format(java.util.Locale.ROOT, "%.${decimals}f", value)
    }

    /** `audit-<model>-<timestamp>`: model lowercased, anything outside a-z, 0-9 and '-' becomes '-'. */
    fun fileBaseName(model: String, timestamp: String): String {
        val slug = model.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "phone" }
        return "audit-$slug-$timestamp"
    }

    fun toMarkdown(report: AuditReport): String = buildString {
        appendLine("# Device audit: ${report.device}")
        appendLine()
        appendLine("- App: ${report.app}")
        appendLine("- Started: ${report.startedAt}")
        appendLine("- Duration: ${report.durationMs} ms")
        appendLine("- Every value below was read or measured on this phone by the in-app audit. Values marked UNVERIFIED or n/a were not measured.")
        for (section in report.sections) {
            appendLine()
            appendLine("## ${section.title}")
            appendLine()
            if (section.error != null) {
                appendLine("**Stopped early:** ${cell(section.error)}")
                appendLine()
            }
            if (section.items.isEmpty()) {
                appendLine("_No values._")
                continue
            }
            appendLine("| Item | Value | Note |")
            appendLine("| --- | --- | --- |")
            for (item in section.items) {
                appendLine("| ${cell(item.key)} | ${cell(item.value)} | ${cell(item.note.orEmpty())} |")
            }
        }
    }

    /** Escapes a value for a Markdown table cell. */
    private fun cell(text: String): String = text.replace("\\", "\\\\").replace("|", "\\|").replace("\r", "").replace("\n", "<br>")
}
