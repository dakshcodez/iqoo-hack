package com.gharparakh.report

import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.Hashing
import com.gharparakh.data.InspectionSnapshot
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.TileInspectionCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 2.0 commissioning sections are signed into report.json and their evidence is verified. */
class ReportCommissioningTest {
    private val wav = "tap wav bytes".toByteArray()
    private val wavSha = Hashing.sha256Hex(wav)
    private val plate = "nameplate photo".toByteArray()
    private val plateSha = Hashing.sha256Hex(plate)

    private fun snapshot(): InspectionSnapshot {
        val base = ReportFixtures.snapshot()
        fun cell(r: Int, c: Int, verdict: String, samples: Int, baseline: Boolean = false, audio: Boolean = false) = TileInspectionCell(
            id = "t$r$c", inspectionId = "insp-1", roomId = "r2", gridRows = 2, gridCols = 2, rowIndex = r, colIndex = c,
            tileNumber = "T${r * 2 + c + 1}", isBaseline = baseline, verdict = verdict, anomalyScore = 0.8123, confidence = 0.6667,
            sampleCount = samples,
            audioPath = if (audio) "inspections/insp-1/media/$wavSha.wav" else null, audioSha256 = if (audio) wavSha else null,
        )
        return base.copy(
            tileCells = listOf(
                cell(0, 0, "SOLID_BASELINE", 3, baseline = true),
                cell(0, 1, "ACOUSTIC_ANOMALY", 3, audio = true),
                cell(1, 0, "UNTESTED", 0),
                cell(1, 1, "UNCERTAIN", 2),
            ),
            promiseRequirements = listOf(
                PromiseRequirement(
                    id = "p1", inspectionId = "insp-1", roomId = "r2", roomName = "Kitchen", itemName = "Exhaust fan",
                    expectedQuantity = 1, expectedBrand = "Havells", rawExcerpt = "Kitchen: 1 exhaust fan (Havells)",
                    observedQuantity = 0, status = "MISSING",
                ),
            ),
            fixtureChecks = listOf(
                FixtureCommissionCheck(
                    id = "x1", inspectionId = "insp-1", roomId = "r2", category = "APPLIANCE", fixtureName = "Chimney",
                    status = "WORKING", brand = "Faber", userConfirmed = true,
                    photoPath = "inspections/insp-1/media/$plateSha.jpg", photoSha256 = plateSha,
                ),
            ),
        )
    }

    private fun build(s: InspectionSnapshot) = ReportBuilder.build(
        s, ReportApp("com.gharparakh", "0.1.0", 1), ReportDevice("vivo", "I2407", "16", 36), "limits",
        endedAtMs = 1_766_000_900_000, zone = ReportFixtures.zone,
    )

    @Test
    fun withoutChecksTheReportBytesAreUnchanged() {
        val text = ReportBuilder.encode(build(ReportFixtures.snapshot())).decodeToString()
        assertFalse(text.contains("tileMaps"))
        assertFalse(text.contains("promiseChecks"))
        assertFalse(text.contains("fixtureChecks"))
    }

    @Test
    fun checksAreWrittenWithRoomCodesLowercaseStatusesAndRoundedScores() {
        val report = build(snapshot())
        val map = report.tileMaps!!.single()
        assertEquals("KIT", map.room)
        assertEquals("baseline-comparison", map.method)
        assertEquals(4, map.tiles.size)
        val anomaly = map.tiles.single { it.number == "T2" }
        assertEquals("acoustic_anomaly", anomaly.verdict)
        assertEquals(0.81, anomaly.anomalyScore, 0.0)
        assertEquals(0.67, anomaly.confidence, 0.0)
        assertEquals(ReportMedia("audio", "media/$wavSha.wav", wavSha), anomaly.audio)
        assertNull(map.tiles.single { it.number == "T3" }.tileType)

        val promise = report.promiseChecks!!.single()
        assertEquals("KIT", promise.room)
        assertEquals("missing", promise.status)
        assertEquals("Kitchen: 1 exhaust fan (Havells)", promise.excerpt)

        val fixture = report.fixtureChecks!!.single()
        assertEquals("appliance", fixture.category)
        assertEquals("working", fixture.status)
        assertEquals(listOf(ReportMedia("photo", "media/$plateSha.jpg", plateSha)), fixture.media)

        assertEquals(3, report.allMedia().size)
    }

    @Test
    fun roomsWithNoTestedTileGetNoMap() {
        val s = snapshot().let { it.copy(tileCells = it.tileCells.map { c -> c.copy(sampleCount = 0) }) }
        assertNull(build(s).tileMaps)
    }

    @Test
    fun verifierChecksCommissioningEvidence() {
        val bytes = ReportBuilder.encode(build(snapshot()))
        val keys = ReportFixtures.keyPair()
        val sig = ReportFixtures.sign(keys, bytes)
        val all = mapOf(
            "media/${ReportFixtures.photoSha}.jpg" to ReportFixtures.photo,
            "media/$wavSha.wav" to wav,
            "media/$plateSha.jpg" to plate,
        )
        val ok = ReportVerifier.verify(ReportFixtures.roundTrip(bytes, sig, all))
        assertTrue(ok.valid)
        assertEquals(3, ok.mediaCount)

        val missing = ReportVerifier.verify(ReportFixtures.roundTrip(bytes, sig, all - "media/$wavSha.wav"))
        assertEquals(CheckId.MEDIA, missing.firstFailure?.id)

        val changed = ReportVerifier.verify(ReportFixtures.roundTrip(bytes, sig, all + ("media/$plateSha.jpg" to "edited".toByteArray())))
        assertEquals(CheckId.MEDIA, changed.firstFailure?.id)
    }
}
