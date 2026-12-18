package com.gharparakh.report

import com.gharparakh.data.InspectionSnapshot
import com.gharparakh.room3d.RoomGeometry
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Turns an inspection into report.json. Pure, so it runs in JVM tests.
 * Enum values are written in lowercase snake case ("hollow_tile", "crack_width").
 */
object ReportBuilder {

    fun build(
        snapshot: InspectionSnapshot,
        app: ReportApp,
        device: ReportDevice,
        disclaimer: String,
        endedAtMs: Long,
        zone: ZoneId,
        /** Captured room shapes by room id. Rooms without one get no `room_geometry`. */
        roomGeometry: Map<String, RoomGeometry> = emptyMap(),
    ): ReportJson {
        val inspection = snapshot.inspection
        val roomCodes = snapshot.rooms.associate { it.id to it.code }
        val findingIdsByRoom = snapshot.findings.groupBy({ it.finding.roomId }, { it.finding.id })
        return ReportJson(
            inspectionId = inspection.id,
            flatLabel = inspection.flatLabel,
            startedAt = isoTime(inspection.startedAt, zone),
            endedAt = isoTime(endedAtMs, zone),
            app = app,
            device = device,
            language = inspection.language,
            rooms = snapshot.rooms.map { room ->
                // A pin for a finding that was deleted, or that is in another room, is left out.
                val geometry = roomGeometry[room.id]?.let { g ->
                    val ids = findingIdsByRoom[room.id].orEmpty().toSet()
                    g.copy(pins = g.pins.filter { it.findingId in ids })
                }
                ReportRoom(room.code, room.name, room.tagSource?.name?.lowercase() ?: "manual", geometry)
            },
            findings = snapshot.findings.sortedBy { it.finding.createdAt }.map { (f, media, measurements) ->
                ReportFinding(
                    id = f.id,
                    room = roomCodes[f.roomId] ?: "?",
                    type = f.type.name.lowercase(),
                    originalType = f.originalType?.name?.lowercase(),
                    source = f.source.name.lowercase(),
                    confidence = f.confidence,
                    severity = f.severity?.name?.lowercase(),
                    surface = f.surfaceLabel,
                    plan = if (f.planX != null && f.planY != null) PlanPoint(f.planX, f.planY) else null,
                    note = f.note,
                    createdAt = isoTime(f.createdAt, zone),
                    model = listOfNotNull(f.modelName, f.modelVersion).joinToString("-").ifEmpty { null },
                    media = media.sortedBy { it.createdAt }.map { m ->
                        ReportMedia(m.kind.name.lowercase(), mediaEntryName(m.path), m.sha256)
                    },
                    measurements = measurements.map { m ->
                        ReportMeasurement(m.kind.name.lowercase(), m.value, m.unit, m.low, m.high, m.method)
                    },
                )
            },
            models = snapshot.findings
                .mapNotNull { (f) -> f.modelName?.let { ReportModel(it, f.modelVersion ?: "") } }
                .distinct(),
            disclaimer = disclaimer,
        )
    }

    fun encode(report: ReportJson): ByteArray = ReportJsonFormat.encodeToString(ReportJson.serializer(), report).toByteArray()

    /** Bundle entry for a stored media file: `inspections/<id>/media/<sha>.jpg` becomes `media/<sha>.jpg`. */
    fun mediaEntryName(storedPath: String): String = BundleLayout.MEDIA_DIR + storedPath.substringAfterLast('/')

    fun isoTime(epochMs: Long, zone: ZoneId): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}
