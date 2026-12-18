package com.gharparakh.roomtag

import com.gharparakh.data.FlatRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** A scan must never select the wrong room: foreign codes, damaged codes and other flats' tags are refused. */
class RoomTagSafetyTest {

    private val flatId = "tower-b-1204"
    private val rooms = listOf(
        FlatRoom("r1", "insp", "LIV", "Living room", 0),
        FlatRoom("r2", "insp", "BR2", "Bedroom 2", 1),
        FlatRoom("r3", "insp", "KIT", "Kitchen", 2),
    )

    /** A light frame with each code drawn at [scale] pixels per module, its top-left corner at the given point. */
    private fun frame(w: Int, h: Int, vararg codes: Triple<String, Int, Pair<Int, Int>>): Frame {
        val stride = w + 32
        val luma = ByteArray(stride * h) { 0xD8.toByte() }
        for ((text, scale, at) in codes) {
            val m = QrCodes.encode(text)
            for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
                for (dy in 0 until scale) for (dx in 0 until scale) {
                    luma[(at.second + y * scale + dy) * stride + at.first + x * scale + dx] = 0x20
                }
            }
        }
        return Frame(luma, stride, w, h)
    }

    private fun decode(f: Frame) = QrCodes.decode(f.luma, f.rowStride, f.width, f.height)

    @Test
    fun foreignCodesAreNeverARoom() {
        val foreign = listOf(
            "https://example.com/gharparakh:v1:tower-b-1204:BR2",
            "upi://pay?pa=shop@bank&am=120",
            "WIFI:S:Flat1204;T:WPA;P:secret;;",
            "BR2",
            "tower-b-1204:BR2",
            "GHARPARAKH:V1:TOWER-B-1204:BR2",
            "gharparakh:v2:tower-b-1204:BR2",
            "gharparakh:v1:tower-b-1204:BR2:LIV",
            "gharparakh:v1:tower-b-1204:",
            "gharparakh:v1::BR2",
            "gharparakh:v1:tower b 1204:BR2",
            "gharparakh:v1:tower-b-1204:BR\u00B2",
            "gharparakh:v1:tower-b-1204:BR2\u0000",
            "x".repeat(40) + "gharparakh:v1:tower-b-1204:BR2",
        )
        for (p in foreign) assertEquals(p, TagMatch.NotATag, RoomTagResolver.resolve(p, flatId, rooms))
    }

    @Test
    fun aForeignCodeDecodesButIsNotTakenAsARoom() {
        val url = "https://example.com/offer?id=42"
        val text = decode(frame(320, 240, Triple(url, 4, 100 to 60)))
        assertEquals(url, text)
        assertEquals(TagMatch.NotATag, RoomTagResolver.resolve(text!!, flatId, rooms))
    }

    @Test
    fun anotherFlatsTagIsRefused() {
        assertEquals(
            TagMatch.OtherFlat("tower-b-1205"),
            RoomTagResolver.resolve(TagCodec.encode(RoomTag("tower-b-1205", "BR2")), flatId, rooms),
        )
        // A flat id that merely starts with this one is still another flat.
        assertEquals(
            TagMatch.OtherFlat("tower-b-12045"),
            RoomTagResolver.resolve(TagCodec.encode(RoomTag("tower-b-12045", "BR2")), flatId, rooms),
        )
    }

    @Test
    fun anotherInspectionsTagIsRefusedWhenTheFlatHasNoLatinLabel() {
        // Labels with no Latin letters or digits fall back to the inspection id.
        val mine = FlatIds.fromLabel("टावर बी", "aaaa1111-2222")
        val theirs = FlatIds.fromLabel("टावर बी", "bbbb3333-4444")
        val match = RoomTagResolver.resolve(TagCodec.encode(RoomTag(theirs, "BR2")), mine, rooms)
        assertEquals(TagMatch.OtherFlat(theirs), match)
    }

    @Test
    fun theSameFlatInspectedAgainKeepsItsCodesByDesign() {
        // Documented behaviour: codes printed for a flat stay valid for its next inspection.
        val first = FlatIds.fromLabel("Tower B, 1204", "first-inspection")
        val second = FlatIds.fromLabel("Tower B, 1204", "second-inspection")
        val match = RoomTagResolver.resolve(TagCodec.encode(RoomTag(first, "KIT")), second, rooms)
        assertEquals(TagMatch.Room(rooms[2]), match)
    }

    @Test
    fun anUnknownRoomOfThisFlatIsNotGuessed() {
        assertEquals(
            TagMatch.UnknownRoom("BR3"),
            RoomTagResolver.resolve(TagCodec.encode(RoomTag(flatId, "BR3")), flatId, rooms),
        )
    }

    /**
     * Damaged codes, from a few flipped modules to far more than error correction can repair,
     * must decode to the right payload or to nothing, never to another room.
     */
    @Test
    fun damagedCodesNeverDecodeToAnotherRoom() {
        val payload = TagCodec.encode(RoomTag(flatId, "BR2"))
        val clean = QrCodes.encode(payload)
        val rnd = Random(20261218)
        var right = 0
        var nothing = 0
        repeat(300) { i ->
            val m = clean.clone()
            val flips = (i % 30) * m.width * m.height / 100 // 0 to 29% of the modules
            repeat(flips) { m.flip(rnd.nextInt(m.width), rnd.nextInt(m.height)) }
            val scale = 4
            val border = 16
            val w = m.width * scale + 2 * border
            val luma = ByteArray(w * w) { 0xD8.toByte() }
            for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) {
                for (dy in 0 until scale) for (dx in 0 until scale) luma[(border + y * scale + dy) * w + border + x * scale + dx] = 0x20
            }
            when (val text = QrCodes.decode(luma, w, w, w)) {
                null -> nothing++
                payload -> right++
                else -> {
                    assertTrue("Damaged code read as another room: $text", TagCodec.decode(text) == null)
                    nothing++
                }
            }
        }
        // Both outcomes must occur, or the test is not exercising damage beyond repair.
        assertTrue("right=$right", right > 0)
        assertTrue("nothing=$nothing", nothing > 0)
    }

    @Test
    fun theTagBeingAimedAtWinsOverAnotherRoomsTagInView() {
        val aimed = TagCodec.encode(RoomTag(flatId, "BR2"))
        val beside = TagCodec.encode(RoomTag(flatId, "KIT"))
        // Aimed code in the middle of a 640x480 frame, another room's code in the corner.
        val f = frame(640, 480, Triple(beside, 3, 12 to 12), Triple(aimed, 4, 262 to 182))
        assertEquals(aimed, decode(f))
    }

    @Test
    fun anotherRoomsTagAtTheEdgeOfTheViewIsNotRead() {
        val beside = TagCodec.encode(RoomTag(flatId, "KIT"))
        val f = frame(640, 480, Triple(beside, 3, 12 to 12))
        // The old decoder read it; the aim zone ignores it.
        assertEquals(beside, QrCodes.decode(f.luma, f.rowStride, f.width, f.height, QrDecodeOptions.BASELINE))
        assertNull(decode(f))
    }

    @Test
    fun aForeignCodeInViewDoesNotHideTheTag() {
        val aimed = TagCodec.encode(RoomTag(flatId, "BR2"))
        val f = frame(640, 480, Triple("https://example.com/offer?id=42", 4, 300 to 30), Triple(aimed, 4, 262 to 200))
        assertEquals(aimed, decode(f))
    }

    @Test
    fun aSharpCodeNearTheDiagonalDecodes() {
        // ZXing's finder search missed this clean frame before the 45-degree pass was added.
        val payload = TagCodec.encode(RoomTag(flatId, "BR2"))
        val f = TagScene(payload, qrPx = 150.0, rollDeg = 135.0, blurSigma = 0.0, noiseSigma = 0.0).render()
        assertEquals(payload, decode(f))
    }

    @Test
    fun anEmptyFrameDecodesToNothing() {
        assertNull(decode(frame(320, 240)))
    }
}
