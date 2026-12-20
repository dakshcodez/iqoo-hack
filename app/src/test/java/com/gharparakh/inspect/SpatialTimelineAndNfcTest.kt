package com.gharparakh.inspect

import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FindingWithEvidence
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Measurement
import com.gharparakh.data.MeasurementKind
import com.gharparakh.data.Media
import com.gharparakh.data.MediaKind
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.TagSource
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.roomtag.NfcPayloadCodec
import com.gharparakh.roomtag.RoomTag
import com.gharparakh.roomtag.TagCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class SpatialTimelineAndNfcTest {

    /** Resource ids cannot be resolved on the JVM, so the fake echoes the id and its arguments. */
    private val fakeText = TimelineText { id, args -> "$id:" + args.joinToString("|") }

    @Test
    fun nfcWellKnownTextPayloadRoundTripsRoomTag() {
        val tag = RoomTag("tower-b-1204", "BR2")
        val encodedString = TagCodec.encode(tag)
        val ndefBody = NfcPayloadCodec.encodeWellKnownTextPayload(encodedString, "en")
        val decodedString = NfcPayloadCodec.decodeWellKnownTextPayload(ndefBody)
        assertEquals(encodedString, decodedString)
        assertEquals(tag, TagCodec.decode(decodedString!!))
    }

    @Test
    fun spatialTimelineOrdersChronologicallyAndIncludesEvidenceAndMeasurements() {
        val living = FlatRoom("r1", "i1", "LIV", "Living room", 0, tagSource = TagSource.QR)
        val kitchen = FlatRoom("r2", "i1", "KIT", "Kitchen", 1, tagSource = TagSource.NFC)

        val f1 = FindingWithEvidence(
            finding = Finding(
                id = "f1", inspectionId = "i1", roomId = "r1",
                type = FindingType.UNEVEN_SURFACE, source = FindingSource.MEASURE,
                surfaceLabel = "Floor", note = "Floor slope check",
                createdAt = 1_700_000_000_000L, userConfirmed = true,
            ),
            media = emptyList(),
            measurements = listOf(Measurement("m1", "f1", MeasurementKind.TILT, 1.8, "deg", 1.7, 1.9, "steady-1s")),
        )
        val f2 = FindingWithEvidence(
            finding = Finding(
                id = "f2", inspectionId = "i1", roomId = "r1",
                type = FindingType.HOLLOW_TILE, source = FindingSource.TAP,
                confidence = 0.84f, surfaceLabel = "Tile T4 (Vitrified)",
                note = "Hollow-like acoustic anomaly", createdAt = 1_700_000_180_000L,
                userConfirmed = true, verificationStatus = "screening",
            ),
            media = listOf(Media("med1", "f2", MediaKind.AUDIO, "inspections/i1/media/ab.wav", "ab".repeat(32), 1_700_000_180_000L)),
            measurements = emptyList(),
        )
        val f3 = FindingWithEvidence(
            finding = Finding(
                id = "f3", inspectionId = "i1", roomId = "r2",
                type = FindingType.OTHER, source = FindingSource.PROMISE,
                surfaceLabel = "Kitchen — Electrical points",
                note = "Shortfall", createdAt = 1_700_000_540_000L,
                userConfirmed = true, verificationStatus = "possible_mismatch",
                expectedSpec = "4x Electrical points", observedCondition = "3 observed",
            ),
            media = listOf(Media("med2", "f3", MediaKind.PHOTO, "inspections/i1/media/cd.jpg", "cd".repeat(32), 1_700_000_540_000L)),
            measurements = emptyList(),
        )

        val timeline = SpatialTimelineBuilder.buildTimeline(listOf(living, kitchen), listOf(f3, f1, f2), fakeText, ZoneOffset.UTC)
        assertEquals(3, timeline.size)
        assertEquals("f1", timeline[0].findingId)
        assertEquals("f2", timeline[1].findingId)
        assertEquals("f3", timeline[2].findingId)
        assertTrue(timeline[1].headline.contains("Tile T4"))
        assertEquals(1, timeline[1].audioCount)
        assertEquals(1, timeline[2].photoCount)
        assertTrue(timeline[2].detail.contains("4x Electrical points"))
        assertTrue(timeline[2].detail.contains("3 observed"))
    }

    @Test
    fun roomCompletionComputesAcrossFourCommissioningPillars() {
        val room = FlatRoom("r1", "i1", "KIT", "Kitchen", 0, tagSource = TagSource.QR)
        val tiles = listOf(
            TileInspectionCell("t1", "i1", "r1", 2, 2, 0, 0, "T1", verdict = "SOLID_BASELINE", sampleCount = 3),
            TileInspectionCell("t2", "i1", "r1", 2, 2, 0, 1, "T2", verdict = "ACOUSTIC_ANOMALY", sampleCount = 3),
        )
        val fixtures = listOf(
            FixtureCommissionCheck("fx1", "i1", "r1", "ELECTRICAL", "Switchboard", status = "WORKING"),
            FixtureCommissionCheck("fx2", "i1", "r1", "PLUMBING", "Sink tap", status = "WORKING"),
        )
        val promises = listOf(
            PromiseRequirement("p1", "i1", "r1", "Kitchen", "Sink", status = "MATCHED", observedCondition = "1 present"),
        )

        val metrics = SpatialTimelineBuilder.computeRoomCompletions(listOf(room), emptyList(), tiles, fixtures, promises)
        assertEquals(1, metrics.size)
        assertEquals(100, metrics.first().completionPercent)
    }
}
