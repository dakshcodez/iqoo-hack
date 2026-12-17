package com.gharparakh.geo.android

import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.MediaKind
import com.gharparakh.data.Measurement
import com.gharparakh.data.MeasurementKind
import java.util.Locale
import java.util.UUID

/**
 * Writes GeoMeasure results as findings with their measurement and evidence.
 * Tilt and flatness have no calibrated range yet (UNVERIFIED until checked against a spirit
 * level, docs/validation.md), so low and high equal the value and the method says so.
 */
class MeasureFindingWriter(
    private val findings: FindingRepository,
    private val media: MediaFileStore,
    private val inspectionId: String,
    private val roomId: String,
) {
    suspend fun saveLevel(m: LevelMeasurement) {
        val id = UUID.randomUUID().toString()
        val flat = m.kind == "flatness"
        val note = if (flat) {
            "Flatness: spread ${f1(m.valueDeg)}° over ${m.points.size} points (about ${f1(m.mmPerMetre)} mm per metre)"
        } else {
            "Tilt: ${f1(m.valueDeg)}° (${f1(m.mmPerMetre)} mm per metre)"
        }
        val value = if (flat) m.mmPerMetre else m.valueDeg
        val measurement = Measurement(
            id = UUID.randomUUID().toString(),
            findingId = id,
            kind = if (flat) MeasurementKind.FLATNESS else MeasurementKind.TILT,
            value = value,
            unit = if (flat) "mm/m" else "deg",
            low = value,
            high = value,
            method = "phone gravity sensor (${m.sensor}); range not yet calibrated",
        )
        findings.add(finding(id, FindingType.UNEVEN_SURFACE, note), measurements = listOf(measurement))
    }

    suspend fun saveCrackWidth(m: CrackMeasurement, photoJpeg: ByteArray?) {
        val id = UUID.randomUUID().toString()
        val e = m.estimate
        val note = "Crack width about ${f2(e.valueMm)} mm (range ${f2(e.lowMm)} to ${f2(e.highMm)} mm), " +
            "scaled from ${m.reference.label}"
        val measurement = Measurement(
            id = UUID.randomUUID().toString(),
            findingId = id,
            kind = MeasurementKind.CRACK_WIDTH,
            value = e.valueMm,
            unit = "mm",
            low = e.lowMm,
            high = e.highMm,
            method = e.method,
        )
        val evidence = photoJpeg?.let { listOf(media.save(inspectionId, id, MediaKind.PHOTO, "jpg", it)) }.orEmpty()
        findings.add(finding(id, FindingType.CRACK, note), evidence, listOf(measurement))
    }

    private fun finding(id: String, type: FindingType, note: String) = Finding(
        id = id,
        inspectionId = inspectionId,
        roomId = roomId,
        type = type,
        source = FindingSource.MEASURE,
        note = note,
        createdAt = System.currentTimeMillis(),
    )

    private fun f1(x: Double) = String.format(Locale.ROOT, "%.1f", x)
    private fun f2(x: Double) = String.format(Locale.ROOT, "%.2f", x)
}
