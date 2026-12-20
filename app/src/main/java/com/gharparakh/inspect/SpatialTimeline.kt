package com.gharparakh.inspect

import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FindingWithEvidence
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.MediaKind
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.fixture.FixtureOpStatus
import com.gharparakh.promise.PromiseStatus
import com.gharparakh.tap.TileScreeningVerdict
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** One chronological event in the Spatial Evidence Timeline (Phase 7). */
data class SpatialTimelineEntry(
    val findingId: String,
    val roomId: String,
    val roomName: String,
    val roomCode: String,
    val timestampMs: Long,
    val formattedTime: String,
    val categoryLabel: String,
    val headline: String,
    val detail: String,
    val photoCount: Int,
    val audioCount: Int,
    val measurementText: String?,
    val confidence: Float?,
    val userConfirmed: Boolean,
    val statusBadge: String,
    val findingType: FindingType,
)

/** Per-room commissioning completion metrics (0..100%). */
data class RoomCompletionMetrics(
    val roomId: String,
    val roomName: String,
    val roomCode: String,
    val tagConfirmed: Boolean,
    val tilesScreened: Int,
    val tilesTotal: Int,
    val fixturesTested: Int,
    val fixturesTotal: Int,
    val promisesVerified: Int,
    val promisesTotal: Int,
    val findingsCount: Int,
    val completionPercent: Int,
)

object SpatialTimelineBuilder {
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

    fun buildTimeline(
        rooms: List<FlatRoom>,
        findings: List<FindingWithEvidence>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SpatialTimelineEntry> {
        val roomMap = rooms.associateBy { it.id }
        return findings
            .sortedBy { it.finding.createdAt }
            .map { item ->
                val f = item.finding
                val room = roomMap[f.roomId]
                val timeStr = Instant.ofEpochMilli(f.createdAt).atZone(zone).format(TIME_FMT)
                val cat = categoryName(f.source, f.type)
                val meas = item.measurements.firstOrNull()?.let { m ->
                    if (m.low != m.high) {
                        String.format(Locale.US, "%.2f %s (%.2f–%.2f)", m.value, m.unit, m.low, m.high)
                    } else {
                        String.format(Locale.US, "%.2f %s", m.value, m.unit)
                    }
                }
                val headline = buildHeadline(f.source, f.type, f.surfaceLabel, f.note, meas)
                val detail = buildList {
                    f.expectedSpec?.takeIf { it.isNotBlank() }?.let { add("Expected: $it") }
                    f.observedCondition?.takeIf { it.isNotBlank() }?.let { add("Observed: $it") }
                    if (isEmpty() && f.note.isNotBlank()) add(f.note)
                }.joinToString(" · ")

                val status = f.verificationStatus?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
                    ?: if (f.userConfirmed) "Confirmed" else "Recorded"

                SpatialTimelineEntry(
                    findingId = f.id,
                    roomId = f.roomId,
                    roomName = room?.name ?: "Unknown room",
                    roomCode = room?.code ?: "?",
                    timestampMs = f.createdAt,
                    formattedTime = timeStr,
                    categoryLabel = cat,
                    headline = headline,
                    detail = detail,
                    photoCount = item.media.count { it.kind == MediaKind.PHOTO || it.kind == MediaKind.PLAN },
                    audioCount = item.media.count { it.kind == MediaKind.AUDIO },
                    measurementText = meas,
                    confidence = f.confidence,
                    userConfirmed = f.userConfirmed,
                    statusBadge = status,
                    findingType = f.type,
                )
            }
    }

    fun computeRoomCompletions(
        rooms: List<FlatRoom>,
        findings: List<FindingWithEvidence>,
        tileCells: List<TileInspectionCell>,
        fixtures: List<FixtureCommissionCheck>,
        promises: List<PromiseRequirement>,
    ): List<RoomCompletionMetrics> {
        return rooms.map { room ->
            val roomFindings = findings.filter { it.finding.roomId == room.id }
            val roomTiles = tileCells.filter { it.roomId == room.id }
            val testedTiles = roomTiles.count { it.verdict != TileScreeningVerdict.UNTESTED.name }
            val roomFixtures = fixtures.filter { it.roomId == room.id }
            val testedFixtures = roomFixtures.count { it.status != FixtureOpStatus.UNTESTED.name }
            val roomPromises = promises.filter { it.roomId == room.id || it.roomName.equals(room.name, ignoreCase = true) }
            val verifiedPromises = roomPromises.count { it.status != PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name || it.observedCondition.isNotBlank() }

            // 4 weighted pillars (25% each):
            // 1. Room visited/tagged or finding logged (25%)
            val p1 = if (room.tagSource != null || roomFindings.isNotEmpty() || testedTiles > 0 || testedFixtures > 0) 25.0 else 0.0
            // 2. Acoustic tile check (25% scaled by tile grid progress, or 25% if tap finding recorded)
            val p2 = when {
                roomTiles.isNotEmpty() -> 25.0 * (testedTiles.toDouble() / roomTiles.size)
                roomFindings.any { it.finding.source == FindingSource.TAP } -> 25.0
                else -> 0.0
            }
            // 3. Fixture commissioning (25% scaled by tested fixtures)
            val p3 = when {
                roomFixtures.isNotEmpty() -> 25.0 * (testedFixtures.toDouble() / roomFixtures.size)
                roomFindings.any { it.finding.source == FindingSource.FIXTURE || it.finding.source == FindingSource.SOUNDSENSE } -> 25.0
                else -> 0.0
            }
            // 4. PromiseCheck or Surface/Measure check (25%)
            val p4 = when {
                roomPromises.isNotEmpty() -> 25.0 * (verifiedPromises.toDouble() / roomPromises.size)
                roomFindings.any { it.finding.source == FindingSource.VISION || it.finding.source == FindingSource.MEASURE || it.finding.source == FindingSource.VOICE } -> 25.0
                else -> 0.0
            }

            RoomCompletionMetrics(
                roomId = room.id,
                roomName = room.name,
                roomCode = room.code,
                tagConfirmed = room.tagSource != null,
                tilesScreened = testedTiles,
                tilesTotal = roomTiles.size,
                fixturesTested = testedFixtures,
                fixturesTotal = roomFixtures.size,
                promisesVerified = verifiedPromises,
                promisesTotal = roomPromises.size,
                findingsCount = roomFindings.size,
                completionPercent = (p1 + p2 + p3 + p4).roundToInt().coerceIn(0, 100),
            )
        }
    }

    private fun categoryName(source: FindingSource, type: FindingType): String = when (source) {
        FindingSource.TAP -> "TileTap Acoustic"
        FindingSource.PROMISE -> "PromiseCheck"
        FindingSource.FIXTURE -> "FixtureCheck"
        FindingSource.SOUNDSENSE -> "SoundSense"
        FindingSource.MEASURE -> "GeoMeasure"
        FindingSource.VISION -> "VisionInspect"
        FindingSource.VOICE -> "VoiceGuide"
        FindingSource.MANUAL -> type.name.lowercase(Locale.US).replace('_', ' ')
    }

    private fun buildHeadline(
        source: FindingSource,
        type: FindingType,
        surface: String?,
        note: String,
        meas: String?,
    ): String = when (source) {
        FindingSource.MEASURE -> "${surface?.replaceFirstChar { it.uppercase() } ?: "Surface"} inclination/dimension recorded${meas?.let { " ($it)" }.orEmpty()}."
        FindingSource.TAP -> {
            if (surface != null && surface.startsWith("Tile ", ignoreCase = true)) {
                "${surface.substringBefore('(').trim()} acoustic anomaly recorded."
            } else {
                "Tile acoustic anomaly recorded${surface?.let { " ($it)" }.orEmpty()}."
            }
        }
        FindingSource.PROMISE -> "Specification discrepancy${surface?.let { ": ${it.substringAfter("— ").trim()}" }.orEmpty()}."
        FindingSource.FIXTURE -> "${surface ?: "Fixture"} commissioning anomaly reported."
        FindingSource.SOUNDSENSE -> "${surface ?: "Acoustic"} operation evidence recorded."
        FindingSource.VISION -> "${type.name.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }} captured${surface?.let { " on $it" }.orEmpty()}."
        FindingSource.VOICE -> note.take(72).ifBlank { "Voice finding logged." }
        FindingSource.MANUAL -> note.take(72).ifBlank { "Manual finding recorded." }
    }
}
