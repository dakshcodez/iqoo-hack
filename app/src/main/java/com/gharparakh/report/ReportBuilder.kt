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
        /** Captured room shapes by room id. Rooms without one get no `roomGeometry`. */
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
                    ReportRoomGeometry.of(g, findingIdsByRoom[room.id].orEmpty().toSet())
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
            tileMaps = tileMaps(snapshot, roomCodes),
            promiseChecks = snapshot.promiseRequirements
                .sortedWith(compareBy({ it.roomName }, { it.itemName }))
                .map { p ->
                    ReportPromiseCheck(
                        room = p.roomId?.let { roomCodes[it] } ?: p.roomName,
                        item = p.itemName,
                        expectedQuantity = p.expectedQuantity,
                        expectedBrand = p.expectedBrand,
                        expectedMaterial = p.expectedMaterial,
                        expectedDimension = p.expectedDimension,
                        expectedFinish = p.expectedFinish,
                        installRequirement = p.installRequirement,
                        observedQuantity = p.observedQuantity,
                        observedBrand = p.observedBrand,
                        observedCondition = p.observedCondition,
                        status = p.status.lowercase(),
                        excerpt = p.rawExcerpt,
                        sourceDocument = p.sourceDocument,
                        findingId = p.findingId,
                        media = listOfNotNull(
                            evidence(p.docMediaPath, p.docMediaSha256),
                            evidence(p.verifyMediaPath, p.verifyMediaSha256),
                        ),
                    )
                }
                .ifEmpty { null },
            fixtureChecks = snapshot.fixtureChecks
                .sortedWith(compareBy({ roomCodes[it.roomId] }, { it.category }, { it.fixtureName }))
                .map { c ->
                    ReportFixtureCheck(
                        room = roomCodes[c.roomId] ?: "?",
                        category = c.category.lowercase(),
                        fixture = c.fixtureName,
                        status = c.status.lowercase(),
                        totalPoints = c.totalPoints,
                        workingPoints = c.workingPoints,
                        brand = c.brand,
                        modelNumber = c.modelNumber,
                        serialNumber = c.serialNumber,
                        promisedSpec = c.promisedSpec,
                        userConfirmed = c.userConfirmed,
                        notes = c.notes,
                        findingId = c.findingId,
                        media = listOfNotNull(evidence(c.photoPath, c.photoSha256), evidence(c.audioPath, c.audioSha256)),
                    )
                }
                .ifEmpty { null },
        )
    }

    /** One tile map per room that has at least one tested tile; untested tiles are listed too. */
    private fun tileMaps(snapshot: InspectionSnapshot, roomCodes: Map<String, String>): List<ReportTileMap>? =
        snapshot.tileCells
            .groupBy { it.roomId }
            .filterValues { cells -> cells.any { it.sampleCount > 0 } }
            .entries
            .sortedBy { roomCodes[it.key] }
            .map { (roomId, cells) ->
                ReportTileMap(
                    room = roomCodes[roomId] ?: "?",
                    rows = cells.maxOf { it.gridRows },
                    cols = cells.maxOf { it.gridCols },
                    method = if (cells.any { it.isBaseline }) "baseline-comparison" else "tap-classifier-only",
                    tiles = cells.sortedWith(compareBy({ it.rowIndex }, { it.colIndex })).map { t ->
                        ReportTile(
                            number = t.tileNumber,
                            row = t.rowIndex,
                            col = t.colIndex,
                            verdict = t.verdict.lowercase(),
                            baseline = t.isBaseline,
                            anomalyScore = round2(t.anomalyScore),
                            confidence = round2(t.confidence),
                            samples = t.sampleCount,
                            tileType = t.tileType.takeIf { t.sampleCount > 0 },
                            findingId = t.findingId,
                            audio = evidence(t.audioPath, t.audioSha256),
                        )
                    },
                )
            }
            .ifEmpty { null }

    /** A stored evidence file as a report entry, or null when the path or its hash is missing. */
    private fun evidence(path: String?, sha256: String?): ReportMedia? {
        if (path.isNullOrBlank() || sha256.isNullOrBlank()) return null
        val kind = when (path.substringAfterLast('.', "").lowercase()) {
            "wav", "m4a", "ogg", "mp3" -> "audio"
            "pdf" -> "document"
            "mp4", "webm" -> "video"
            else -> "photo"
        }
        return ReportMedia(kind, mediaEntryName(path), sha256.lowercase())
    }

    private fun round2(v: Double): Double = Math.round(v * 100) / 100.0

    fun encode(report: ReportJson): ByteArray = ReportJsonFormat.encodeToString(ReportJson.serializer(), report).toByteArray()

    /** Bundle entry for a stored media file: `inspections/<id>/media/<sha>.jpg` becomes `media/<sha>.jpg`. */
    fun mediaEntryName(storedPath: String): String = BundleLayout.MEDIA_DIR + storedPath.substringAfterLast('/')

    fun isoTime(epochMs: Long, zone: ZoneId): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}
