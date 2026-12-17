package com.gharparakh.roomtag

import com.gharparakh.data.FlatRoom
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR encode and decode with ZXing. Pure JVM code, so it is unit-tested. */
object QrCodes {

    /** One bit per QR module, no quiet zone. Callers draw the white margin themselves. */
    fun encode(text: String): BitMatrix = QRCodeWriter().encode(
        text,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )

    private val decodeHints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    /**
     * Decodes a QR code from an 8-bit luminance image (the Y plane of a camera frame).
     * [rowStride] is the number of bytes per row, which can be larger than [width].
     * Returns null when no QR code is found.
     */
    fun decode(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        return try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), decodeHints).text
        } catch (_: ReaderException) {
            null
        }
    }
}

/** What a scanned payload means for the inspection that is open. */
sealed interface TagMatch {
    data class Room(val room: FlatRoom) : TagMatch
    data class OtherFlat(val flatId: String) : TagMatch
    data class UnknownRoom(val roomCode: String) : TagMatch
    data object NotATag : TagMatch
}

object RoomTagResolver {
    fun resolve(payload: String, flatId: String, rooms: List<FlatRoom>): TagMatch {
        val tag = TagCodec.decode(payload) ?: return TagMatch.NotATag
        if (!tag.flatId.equals(flatId, ignoreCase = true)) return TagMatch.OtherFlat(tag.flatId)
        val room = rooms.firstOrNull { it.code.equals(tag.roomCode, ignoreCase = true) }
            ?: return TagMatch.UnknownRoom(tag.roomCode)
        return TagMatch.Room(room)
    }
}
