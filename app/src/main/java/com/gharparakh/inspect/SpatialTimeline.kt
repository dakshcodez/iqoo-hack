package com.gharparakh.inspect

import androidx.annotation.StringRes
import com.gharparakh.R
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
import com.gharparakh.ui.labelRes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Resolves a string resource to text; the screen backs it with Android resources, tests with a fake. */
fun interface TimelineText {
    fun get(@StringRes id: Int, vararg args: Any): String
}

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
        text: TimelineText,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SpatialTimelineEntry> {
        val roomMap = rooms.associateBy { it.id }
        return findings
            .sortedBy { it.finding.createdAt }
            .map { item ->
                val f = item.finding
                val room = roomMap[f.roomId]
                val timeStr = Instant.ofEpochMilli(f.createdAt).atZone(zone).format(TIME_FMT)
                val cat = categoryName(text, f.source, f.type)
                val meas = item.measurements.firstOrNull()?.let { m ->
                    if (m.low != m.high) {
                        String.format(Locale.US, "%.2f %s (%.2f–%.2f)", m.value, m.unit, m.low, m.high)
                    } else {
                        String.format(Locale.US, "%.2f %s", m.value, m.unit)
                    }
                }
                val headline = buildHeadline(text, f.source, f.type, f.surfaceLabel, f.note, meas)
                val detail = buildList {
                    f.expectedSpec?.takeIf { it.isNotBlank() }?.let { add(text.get(R.string.timeline_expected, it)) }
                    f.observedCondition?.takeIf { it.isNotBlank() }?.let { add(text.get(R.string.timeline_observed, it)) }
                    if (isEmpty() && f.note.isNotBlank()) add(f.note)
                }.joinToString(" · ")

                val status = statusLabel(text, f.verificationStatus, f.userConfirmed)

                SpatialTimelineEntry(
                    findingId = f.id,
                    roomId = f.roomId,
                    roomName = room?.name ?: text.get(R.string.timeline_unknown_room),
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

    private fun categoryName(text: TimelineText, source: FindingSource, type: FindingType): String = when (source) {
        FindingSource.TAP -> text.get(R.string.timeline_cat_tap)
        FindingSource.PROMISE -> text.get(R.string.timeline_cat_promise)
        FindingSource.FIXTURE -> text.get(R.string.timeline_cat_fixture)
        FindingSource.SOUNDSENSE -> text.get(R.string.timeline_cat_soundsense)
        FindingSource.MEASURE -> text.get(R.string.timeline_cat_measure)
        FindingSource.VISION -> text.get(R.string.timeline_cat_vision)
        FindingSource.VOICE -> text.get(R.string.timeline_cat_voice)
        FindingSource.MANUAL -> text.get(type.labelRes())
    }

    /** Known verification codes get a translated label; anything else falls back to the raw code, spaced out. */
    private fun statusLabel(text: TimelineText, code: String?, userConfirmed: Boolean): String = when (code) {
        null -> text.get(if (userConfirmed) R.string.timeline_status_confirmed else R.string.timeline_status_recorded)
        "confirmed" -> text.get(R.string.timeline_status_confirmed)
        "manual_verification", "requires_manual_verification" -> text.get(R.string.timeline_status_manual)
        "screening" -> text.get(R.string.timeline_status_screening)
        "possible_mismatch" -> text.get(R.string.timeline_status_possible_mismatch)
        "matched" -> text.get(R.string.timeline_status_matched)
        "missing" -> text.get(R.string.timeline_status_missing)
        else -> code.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    private fun buildHeadline(
        text: TimelineText,
        source: FindingSource,
        type: FindingType,
        surface: String?,
        note: String,
        meas: String?,
    ): String = when (source) {
        FindingSource.MEASURE -> {
            val name = surface?.replaceFirstChar { it.uppercase() } ?: text.get(R.string.timeline_surface_default)
            if (meas != null) text.get(R.string.timeline_hl_measure_meas, name, meas) else text.get(R.string.timeline_hl_measure, name)
        }
        FindingSource.TAP -> when {
            surface != null && surface.startsWith("Tile ", ignoreCase = true) ->
                text.get(R.string.timeline_hl_tap_tile, surface.substringBefore('(').trim())
            surface != null -> text.get(R.string.timeline_hl_tap_surface, surface)
            else -> text.get(R.string.timeline_hl_tap)
        }
        FindingSource.PROMISE ->
            if (surface != null) text.get(R.string.timeline_hl_promise_item, surface.substringAfter("— ").trim())
            else text.get(R.string.timeline_hl_promise)
        FindingSource.FIXTURE -> text.get(R.string.timeline_hl_fixture, surface ?: text.get(R.string.timeline_fixture_default))
        FindingSource.SOUNDSENSE -> text.get(R.string.timeline_hl_sound, surface ?: text.get(R.string.timeline_sound_default))
        FindingSource.VISION ->
            if (surface != null) text.get(R.string.timeline_hl_vision_on, text.get(type.labelRes()), surface)
            else text.get(R.string.timeline_hl_vision, text.get(type.labelRes()))
        FindingSource.VOICE -> note.take(72).ifBlank { text.get(R.string.timeline_hl_voice_default) }
        FindingSource.MANUAL -> note.take(72).ifBlank { text.get(R.string.timeline_hl_manual_default) }
    }
}
