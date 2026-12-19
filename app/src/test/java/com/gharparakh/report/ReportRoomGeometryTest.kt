package com.gharparakh.report

import com.gharparakh.report.ReportFixtures.keyPair
import com.gharparakh.report.ReportFixtures.roundTrip
import com.gharparakh.report.ReportFixtures.sign
import com.gharparakh.room3d.GeometrySource
import com.gharparakh.room3d.RoomGeometry
import com.gharparakh.room3d.WallPin
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The optional `roomGeometry` per room in report.json (Final-round 3D capture). */
class ReportRoomGeometryTest {

    private val geometry = RoomGeometry.rectangle(4.2, 3.1, 2.8, GeometrySource.AR)
        .withPin(WallPin("f1", wall = 1, along = 1.2, height = 0.4))
        .withPin(WallPin("deleted-finding", wall = 0, along = 1.0, height = 1.0))

    private fun bytes(geo: Map<String, RoomGeometry>): ByteArray = ReportBuilder.encode(
        ReportBuilder.build(
            ReportFixtures.snapshot(),
            ReportApp("com.gharparakh", "0.1.0", 1),
            ReportDevice("vivo", "I2407", "16", 36),
            "A signature proves this report was not changed after signing.",
            endedAtMs = 1_766_000_900_000,
            zone = ReportFixtures.zone,
            roomGeometry = geo,
        ),
    )

    @Test
    fun withoutGeometryTheReportIsUnchanged() {
        val text = bytes(emptyMap()).decodeToString()
        assertFalse(text.contains("roomGeometry"))
        // Same bytes as the builder's default, which is what every report before this change used.
        assertTrue(bytes(emptyMap()).contentEquals(ReportFixtures.reportBytes()))
    }

    @Test
    fun geometryIsWrittenOnlyForItsRoomAndDropsPinsOfMissingFindings() {
        val report = ReportJsonFormat.decodeFromString(ReportJson.serializer(), bytes(mapOf("r1" to geometry)).decodeToString())
        val bedroom = report.rooms.single { it.code == "BR2" }
        val kitchen = report.rooms.single { it.code == "KIT" }
        assertNull(kitchen.roomGeometry)
        val g = bedroom.roomGeometry!!
        assertEquals("ar", g.source)
        assertTrue(g.estimate)
        assertEquals("m", g.unit)
        assertEquals(2.8, g.ceilingHeight, 0.0)
        assertEquals(listOf(ReportWallPin("f1", 1, 1.2, 0.4)), g.pins)
    }

    @Test
    fun sizesAreSignedToTheCentimetreAndMarkedAsEstimates() {
        val raw = RoomGeometry.rectangle(4.2139871, 3.0987654, 2.7654321, GeometrySource.AR)
            .withPin(WallPin("f1", wall = 1, along = 1.23456, height = 0.40404))
        val text = bytes(mapOf("r1" to raw)).decodeToString()
        assertTrue(text.contains("\"roomGeometry\""))
        assertTrue(text.contains("\"ceilingHeight\": 2.77"))
        assertTrue(text.contains("\"x\": 4.21"))
        assertTrue(text.contains("\"y\": 3.1"))
        assertTrue(text.contains("\"floorArea\": 13.06"))
        assertTrue(text.contains("\"along\": 1.23"))
        assertTrue(text.contains("\"estimate\": true"))
        assertFalse("no raw doubles", text.contains("4.2139871") || text.contains("2.7654321"))
        // Every key in the signed geometry is camelCase, like the rest of report.json.
        assertFalse(Regex("\"[a-z]+_[a-z_]+\":").containsMatchIn(text))
    }

    @Test
    fun aSignedReportWithGeometryVerifies() {
        val b = bytes(mapOf("r1" to geometry))
        val result = ReportVerifier.verify(roundTrip(b, sign(keyPair(), b)))
        assertTrue(result.valid)
        assertEquals(13.02, result.report!!.rooms.first().roomGeometry!!.floorArea, 1e-9)
    }

    @Test
    fun editingTheCeilingHeightBreaksTheSignature() {
        val b = bytes(mapOf("r1" to geometry))
        val bundle = roundTrip(b, sign(keyPair(), b))
        val edited = b.decodeToString().replace("\"ceilingHeight\": 2.8", "\"ceilingHeight\": 3.8")
        assertFalse(edited == b.decodeToString())

        val result = ReportVerifier.verify(bundle.copy(reportBytes = edited.toByteArray()))
        assertFalse(result.valid)
        assertEquals(CheckId.PAYLOAD_HASH, result.firstFailure?.id)
        assertEquals(CheckStatus.FAIL, result.checks.single { it.id == CheckId.SIGNATURE }.status)
    }

    /** report.json's rooms as the verifier before this change read them. */
    @Serializable private data class OldRoom(val code: String, val name: String, val tag: String)
    @Serializable private data class OldReport(val schema: String, val rooms: List<OldRoom>)

    @Test
    fun anOlderReaderStillReadsAReportWithGeometry() {
        // The app's reports have always been read with ignoreUnknownKeys = true.
        val oldReader = Json { ignoreUnknownKeys = true }
        val old = oldReader.decodeFromString(OldReport.serializer(), bytes(mapOf("r1" to geometry)).decodeToString())
        assertEquals(listOf("BR2", "KIT"), old.rooms.map { it.code })
    }

    @Test
    fun aReportWrittenBeforeTheChangeStillReads() {
        val oldStyle = """{"schema":"gharparakh.report/1","inspectionId":"i","flatLabel":"A","startedAt":"s","endedAt":"e",
            |"app":{"id":"a","version":"v","build":1},"device":{"manufacturer":"m","model":"x","android":"16","sdk":36},
            |"language":"en","rooms":[{"code":"BR2","name":"Bedroom 2","tag":"qr"}],"findings":[],"disclaimer":"d"}""".trimMargin()
        val report = ReportJsonFormat.decodeFromString(ReportJson.serializer(), oldStyle)
        assertNull(report.rooms.single().roomGeometry)
    }
}
