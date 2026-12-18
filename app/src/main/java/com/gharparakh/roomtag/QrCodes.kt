package com.gharparakh.roomtag

import com.gharparakh.data.FlatRoom
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Which extra passes [QrCodes.decode] makes over a frame. Every pass after the first runs only when
 * the earlier ones found no room tag, so a frame with a clear tag costs one pass. The choice of
 * [DEFAULT] is measured in `QrDecodeBenchmark` and logged in docs/validation.md.
 */
data class QrDecodeOptions(
    /** ZXing's slower, more thorough finder-pattern search. */
    val tryHarder: Boolean,
    /** A second pass with one global threshold, after the local-block HybridBinarizer. */
    val globalHistogramFallback: Boolean,
    /** A pass on the inverted image, for light codes on dark backgrounds. */
    val invertedRetry: Boolean,
    /**
     * A pass on the frame turned 45 degrees. ZXing's finder search misses some codes that sit
     * near a diagonal, even sharp ones; turned 45 degrees they sit square.
     */
    val rotatedRetry: Boolean,
    /** A pass on the centre of the frame only. */
    val centreCropRetry: Boolean,
    /** A pass on the frame averaged down to half size, which smooths noise and blur. */
    val downscaleRetry: Boolean,
    /** Find every QR code in the frame and prefer a room tag, the one nearest the centre. */
    val allCodes: Boolean,
) {
    companion object {
        /** What the analyzer did before the benchmark: one HybridBinarizer pass, QR only. */
        val BASELINE = QrDecodeOptions(
            tryHarder = false,
            globalHistogramFallback = false,
            invertedRetry = false,
            rotatedRetry = false,
            centreCropRetry = false,
            downscaleRetry = false,
            allCodes = false,
        )
        val DEFAULT = BASELINE
    }
}

/** QR encode and decode with ZXing. Pure JVM code, so it is unit-tested. */
object QrCodes {

    /** Error correction for printed room tags; see DECISIONS.md for the level chosen. */
    val TAG_EC_LEVEL: ErrorCorrectionLevel = ErrorCorrectionLevel.M

    /** One bit per QR module, no quiet zone. Callers draw the white margin themselves. */
    fun encode(text: String, ecLevel: ErrorCorrectionLevel = TAG_EC_LEVEL): BitMatrix = QRCodeWriter().encode(
        text,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ecLevel),
    )

    private val fastHints: Map<DecodeHintType, Any> = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
    private val hardHints: Map<DecodeHintType, Any> = fastHints + (DecodeHintType.TRY_HARDER to true)

    /**
     * Decodes a QR code from an 8-bit luminance image (the Y plane of a camera frame).
     * [rowStride] is the number of bytes per row, which can be larger than [width].
     * Returns a room tag's payload when one is found, else any other QR code's text (so the
     * screen can say "not a room tag"), else null. The camera analyzer calls exactly this.
     */
    fun decode(
        luminance: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
        options: QrDecodeOptions = QrDecodeOptions.DEFAULT,
    ): String? {
        val hints = if (options.tryHarder) hardHints else fastHints
        var other: String? = null

        /** Returns a room tag's payload, or null after remembering the first other code seen. */
        fun pass(source: LuminanceSource, global: Boolean = false): String? {
            val bitmap = BinaryBitmap(if (global) GlobalHistogramBinarizer(source) else HybridBinarizer(source))
            val results = read(bitmap, hints, options.allCodes)
            if (results.isEmpty()) return null
            val cx = source.width / 2f
            val cy = source.height / 2f
            val tag = results.filter { TagCodec.decode(it.text) != null }.minByOrNull { r ->
                val pts = r.resultPoints.orEmpty().filterNotNull()
                if (pts.isEmpty()) Float.MAX_VALUE else {
                    val dx = pts.map { it.x }.average().toFloat() - cx
                    val dy = pts.map { it.y }.average().toFloat() - cy
                    dx * dx + dy * dy
                }
            }
            if (tag == null && other == null) other = results.first().text
            return tag?.text
        }

        val full = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        pass(full)?.let { return it }
        if (options.globalHistogramFallback) pass(full, global = true)?.let { return it }
        if (options.invertedRetry) pass(full.invert())?.let { return it }
        if (options.rotatedRetry) pass(rotated45(luminance, rowStride, width, height))?.let { return it }
        if (options.centreCropRetry) {
            val w = width * 3 / 5
            val h = height * 3 / 5
            val crop = PlanarYUVLuminanceSource(luminance, rowStride, height, (width - w) / 2, (height - h) / 2, w, h, false)
            pass(crop)?.let { return it }
        }
        if (options.downscaleRetry && width >= 160 && height >= 120) {
            pass(halfSize(luminance, rowStride, width, height))?.let { return it }
        }
        return other
    }

    private fun read(bitmap: BinaryBitmap, hints: Map<DecodeHintType, Any>, all: Boolean): List<Result> {
        if (all) {
            try {
                val many = QRCodeMultiReader().decodeMultiple(bitmap, hints)
                if (many.isNotEmpty()) return many.toList()
            } catch (_: ReaderException) {
                // Fall through to the single-code reader, whose finder search differs.
            }
        }
        return try {
            listOf(QRCodeReader().decode(bitmap, hints))
        } catch (_: ReaderException) {
            emptyList()
        }
    }

    /**
     * The frame turned 45 degrees about its centre, bilinear, on a square canvas large enough
     * to keep every pixel. The uncovered corners are mid grey.
     */
    private fun rotated45(luminance: ByteArray, rowStride: Int, width: Int, height: Int): LuminanceSource {
        val side = ((width + height) * HALF_SQRT2).toInt() + 1
        val out = ByteArray(side * side) { 0x80.toByte() }
        val half = side / 2.0
        val cx = width / 2.0
        val cy = height / 2.0
        for (y in 0 until side) {
            val dy = y + 0.5 - half
            for (x in 0 until side) {
                val dx = x + 0.5 - half
                // Inverse rotation: where in the source this output pixel comes from.
                val sx = (dx + dy) * HALF_SQRT2 + cx - 0.5
                val sy = (dy - dx) * HALF_SQRT2 + cy - 0.5
                if (sx < 0 || sy < 0 || sx >= width - 1 || sy >= height - 1) continue
                val x0 = sx.toInt()
                val y0 = sy.toInt()
                val fx = sx - x0
                val fy = sy - y0
                val i = y0 * rowStride + x0
                val a = (luminance[i].toInt() and 0xFF) * (1 - fx) + (luminance[i + 1].toInt() and 0xFF) * fx
                val b = (luminance[i + rowStride].toInt() and 0xFF) * (1 - fx) + (luminance[i + rowStride + 1].toInt() and 0xFF) * fx
                out[y * side + x] = (a * (1 - fy) + b * fy + 0.5).toInt().toByte()
            }
        }
        return PlanarYUVLuminanceSource(out, side, side, 0, 0, side, side, false)
    }

    private const val HALF_SQRT2 = 0.70710678118654752

    /** Averages 2x2 blocks into a new half-size luminance image. */
    private fun halfSize(luminance: ByteArray, rowStride: Int, width: Int, height: Int): LuminanceSource {
        val w = width / 2
        val h = height / 2
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val r0 = 2 * y * rowStride
            val r1 = r0 + rowStride
            for (x in 0 until w) {
                val c = 2 * x
                val sum = (luminance[r0 + c].toInt() and 0xFF) + (luminance[r0 + c + 1].toInt() and 0xFF) +
                    (luminance[r1 + c].toInt() and 0xFF) + (luminance[r1 + c + 1].toInt() and 0xFF)
                out[y * w + x] = (sum shr 2).toByte()
            }
        }
        return PlanarYUVLuminanceSource(out, w, h, 0, 0, w, h, false)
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
