package com.gharparakh.roomtag

import com.gharparakh.data.FlatRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoomTagQrTest {

    /** Renders a QR matrix as a camera-like luminance frame: [scale] pixels per module, white border, padded rows. */
    private fun frame(payload: String, scale: Int = 4, border: Int = 24, padding: Int = 0): Triple<ByteArray, Int, Pair<Int, Int>> {
        val m = QrCodes.encode(payload)
        val width = m.width * scale + 2 * border
        val height = m.height * scale + 2 * border
        val rowStride = width + padding
        val luma = ByteArray(rowStride * height) { 0xE0.toByte() }
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (!m[x, y]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                luma[(border + y * scale + dy) * rowStride + border + x * scale + dx] = 0x20
            }
        }
        return Triple(luma, rowStride, width to height)
    }

    @Test
    fun roomTagSurvivesEncodeAndDecode() {
        val payload = TagCodec.encode(RoomTag("tower-b-1204", "BR2"))
        val (luma, stride, size) = frame(payload)
        assertEquals(payload, QrCodes.decode(luma, stride, size.first, size.second))
    }

    @Test
    fun decodesFramesWithRowPadding() {
        // Camera Y planes often have rowStride > width.
        val payload = "gharparakh:v1:b1204:KIT"
        val (luma, stride, size) = frame(payload, scale = 3, padding = 64)
        assertEquals(payload, QrCodes.decode(luma, stride, size.first, size.second))
    }

    /** A 640 x 480 frame with the code drawn with its top-left corner at ([x], [y]). */
    private fun placed(payload: String, x: Int, y: Int, scale: Int = 4): ByteArray {
        val m = QrCodes.encode(payload)
        val luma = ByteArray(640 * 480) { 0xE0.toByte() }
        for (my in 0 until m.height) for (mx in 0 until m.width) {
            if (!m[mx, my]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) luma[(y + my * scale + dy) * 640 + x + mx * scale + dx] = 0x20
        }
        return luma
    }

    @Test
    fun aTagInTheCornerIsReportedAsOffCentreNotRead() {
        val payload = TagCodec.encode(RoomTag("tower-b-1204", "BR2"))
        val corner = QrCodes.decodeAimed(placed(payload, 24, 24), 640, 640, 480)
        assertNull(corner.payload)
        assertEquals(true, corner.offCentreTag)
        val m = QrCodes.encode(payload)
        val centred = QrCodes.decodeAimed(placed(payload, 320 - m.width * 2, 240 - m.height * 2), 640, 640, 480)
        assertEquals(payload, centred.payload)
        assertEquals(false, centred.offCentreTag)
    }

    @Test
    fun blankFrameDecodesToNull() {
        assertNull(QrCodes.decode(ByteArray(320 * 240) { 0x80.toByte() }, 320, 320, 240))
    }

    @Test
    fun flatIdIsAStableSlugOfTheLabel() {
        assertEquals("tower-b-1204", FlatIds.fromLabel("Tower B, 1204", "id"))
        assertEquals("tower-b-1204", FlatIds.fromLabel("  tower b  1204 ", "other-id"))
        assertEquals("1204", FlatIds.fromLabel("टावर बी 1204", "id"))
        assertEquals("i-ab12cd34ef56", FlatIds.fromLabel("टावर बी", "ab12cd34-ef56-7890"))
        val long = FlatIds.fromLabel("A very long flat label that goes on and on, block 7", "id")
        assertEquals(true, long.length <= 32 && !long.endsWith("-"))
        // Every derived id must be encodable in a tag.
        TagCodec.encode(RoomTag(long, "BR1"))
    }

    private val rooms = listOf(
        FlatRoom("r1", "insp", "LIV", "Living room", 0),
        FlatRoom("r2", "insp", "BR2", "Bedroom 2", 1),
    )

    @Test
    fun resolvesThisFlatsRoom() {
        val match = RoomTagResolver.resolve("gharparakh:v1:tower-b-1204:br2", "tower-b-1204", rooms)
        assertEquals(TagMatch.Room(rooms[1]), match)
    }

    @Test
    fun reportsOtherFlatUnknownRoomAndForeignCodes() {
        assertEquals(TagMatch.OtherFlat("b1205"), RoomTagResolver.resolve("gharparakh:v1:b1205:BR2", "tower-b-1204", rooms))
        assertEquals(TagMatch.UnknownRoom("BA2"), RoomTagResolver.resolve("gharparakh:v1:tower-b-1204:BA2", "tower-b-1204", rooms))
        assertEquals(TagMatch.NotATag, RoomTagResolver.resolve("https://example.com", "tower-b-1204", rooms))
    }
}
