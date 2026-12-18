package com.gharparakh.roomtag

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** A rendered camera frame: the Y plane, with row padding as camera buffers often have. */
class Frame(val luma: ByteArray, val rowStride: Int, val width: Int, val height: Int)

/** What else is in the frame besides the tag being aimed at. */
enum class Clutter { NONE, TEXT, ONE_FOREIGN_QR, TWO_FOREIGN_QR_AND_TEXT, OTHER_ROOM_TAG }

/**
 * One synthetic view of a printed room tag through a phone camera. Distances are in millimetres on
 * the paper; the camera is a pinhole with a 70 degree horizontal field of view, close to a phone's
 * main camera. Everything here is a model, not a measurement: it only ranks decoder settings.
 */
data class TagScene(
    val payload: String,
    val ec: ErrorCorrectionLevel = QrCodes.TAG_EC_LEVEL,
    /** QR side length in frame pixels if it faced the camera squarely. */
    val qrPx: Double = 110.0,
    /** Turn about the vertical axis, degrees: looking at a door-frame sticker from the side. */
    val tiltDeg: Double = 0.0,
    /** Turn about the horizontal axis, degrees. */
    val pitchDeg: Double = 0.0,
    /** In-plane rotation, degrees. */
    val rollDeg: Double = 0.0,
    /** Tag centre offset from the frame centre, pixels. */
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.0,
    /** Bow of the paper across its width toward the camera, mm at the edges. */
    val curlMm: Double = 0.0,
    val blurSigma: Double = 0.7,
    val motionPx: Double = 0.0,
    val motionAngleDeg: Double = 0.0,
    /** Read noise, 8-bit levels, before the camera's gain. */
    val noiseSigma: Double = 2.5,
    /** Scene light relative to a lit room. Auto exposure makes up for at most 4x. */
    val light: Double = 1.0,
    /** 1 is full contrast; lower values wash the image toward mid grey (haze, flare). */
    val contrast: Double = 1.0,
    /** Peak of a specular glare blob on the paper, as a multiple of white. */
    val glare: Double = 0.0,
    val glareU: Double = 0.0,
    val glareV: Double = 0.0,
    /** JPEG quality 1..100, or 0 for the raw Y plane. */
    val jpegQuality: Int = 0,
    /** Fraction of the QR's area covered by a finger from one side, 0..0.15. */
    val occlusion: Double = 0.0,
    val occlusionSide: Int = 0,
    /** Where along that side the finger sits, 0..0.7 of the side; near 0 or 0.7 it covers a finder pattern. */
    val occlusionAlong: Double = 0.25,
    val clutter: Clutter = Clutter.NONE,
    /** Payload of another room's tag, used when [clutter] is [Clutter.OTHER_ROOM_TAG]. */
    val otherTag: String? = null,
    val seed: Long = 0,
) {
    fun render(width: Int = 640, height: Int = 480, padding: Int = 64): Frame {
        val rnd = Random(seed)
        val wall = background(width, height, rnd)
        val paper = paperTexture()
        val f = width / 2 / kotlin.math.tan(35.0 * PI / 180)
        val z = f * QR_MM / qrPx
        val c = doubleArrayOf(offsetX * z / f, offsetY * z / f, z)
        val r = rotation(tiltDeg, pitchDeg, rollDeg)
        val n = doubleArrayOf(r[2], r[5], r[8]) // third column: paper normal
        val nc = n[0] * c[0] + n[1] * c[1] + n[2] * c[2]

        // Light: a soft gradient across the frame and a little vignetting.
        val gx = rnd.nextDouble(-0.15, 0.15)
        val gy = rnd.nextDouble(-0.15, 0.15)
        val gain = min(1.0 / light, 4.0)
        val exposure = light * gain

        val img = FloatArray(width * height)
        val ss = 2 // supersampling per axis
        for (py in 0 until height) for (px in 0 until width) {
            var acc = 0.0
            for (sy in 0 until ss) for (sx in 0 until ss) {
                val dx = (px + (sx + 0.5) / ss - width / 2.0) / f
                val dy = (py + (sy + 0.5) / ss - height / 2.0) / f
                acc += sample(paper, wall, width, px, py, dx, dy, c, r, n, nc)
            }
            val nx = (px - width / 2.0) / width
            val ny = (py - height / 2.0) / height
            val lighting = (1 + gx * nx * 2 + gy * ny * 2) * (1 - 0.35 * (nx * nx + ny * ny))
            img[py * width + px] = (acc / (ss * ss) * lighting * exposure * 255).toFloat()
        }

        var out = img
        if (motionPx > 0.5) out = motionBlur(out, width, height, motionPx, motionAngleDeg)
        if (blurSigma > 0.05) out = gaussianBlur(out, width, height, blurSigma)

        val stride = width + padding
        val luma = ByteArray(stride * height)
        val mid = 0.5 * 255 * exposure
        for (y in 0 until height) for (x in 0 until width) {
            var v = out[y * width + x].toDouble()
            v = v * contrast + (1 - contrast) * mid
            // Read noise grows with the gain; shot noise grows with the signal.
            val sigma = sqrt((noiseSigma * gain).let { it * it } + 0.25 * max(v, 0.0))
            v += gaussian(rnd) * sigma
            luma[y * stride + x] = v.roundToInt().coerceIn(0, 255).toByte()
        }
        if (jpegQuality in 1..100) jpeg(luma, stride, width, height, jpegQuality)
        return Frame(luma, stride, width, height)
    }

    private fun sample(
        paper: Texture, wall: FloatArray, width: Int, px: Int, py: Int,
        dx: Double, dy: Double, c: DoubleArray, r: DoubleArray, n: DoubleArray, nc: Double,
    ): Double {
        val nd = n[0] * dx + n[1] * dy + n[2]
        if (abs(nd) < 1e-6) return wall[py * width + px].toDouble()
        var w = 0.0
        var u = 0.0
        var v = 0.0
        // The curl moves the paper along its normal by w(u); two fixed-point steps are plenty.
        repeat(if (curlMm > 0) 3 else 1) {
            val t = (nc - w) / nd
            val qx = t * dx - c[0]
            val qy = t * dy - c[1]
            val qz = t - c[2]
            u = r[0] * qx + r[3] * qy + r[6] * qz // R^T q
            v = r[1] * qx + r[4] * qy + r[7] * qz
            val e = (u / (paper.wMm / 2)).coerceIn(-1.0, 1.0)
            w = -curlMm * e * e
        }
        // Texture coordinates: the QR centre is at (qrCx, qrCy) on the paper.
        val tu = u + paper.qrCx
        val tv = v + paper.qrCy
        if (tu < 0 || tv < 0 || tu >= paper.wMm || tv >= paper.hMm) return wall[py * width + px].toDouble()
        var albedo = paper.at(tu, tv)
        if (glare > 0) {
            val gu = u - glareU * QR_MM / 2
            val gv = v - glareV * QR_MM / 2
            albedo += glare * exp(-(gu * gu + gv * gv) / (2 * (QR_MM * 0.18) * (QR_MM * 0.18)))
        }
        return albedo
    }

    /** The printed cell: QR at the size and position RoomTagSheetPdf uses, room name, payload, cut line. */
    private fun paperTexture(): Texture {
        val pt = 25.4 / 72
        val cellW = (RoomTagSheetPdf.PAGE_W - 2 * RoomTagSheetPdf.MARGIN) / RoomTagSheetPdf.COLS
        val top = RoomTagSheetPdf.MARGIN + RoomTagSheetPdf.HEADER
        val cellH = (RoomTagSheetPdf.PAGE_H - top - RoomTagSheetPdf.MARGIN - RoomTagSheetPdf.FOOTER) / RoomTagSheetPdf.ROWS
        val scale = 3.0 // texture pixels per point
        val tw = ceil(cellW * scale).toInt()
        val th = ceil(cellH * scale).toInt()
        val img = BufferedImage(tw, th, BufferedImage.TYPE_BYTE_GRAY)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color(PAPER, PAPER, PAPER)
        g.fillRect(0, 0, tw, th)
        g.color = Color(190, 190, 190)
        g.stroke = BasicStroke(0.75f * scale.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(12f, 12f), 0f)
        g.drawRect(0, 0, tw - 1, th - 1)

        val m = QrCodes.encode(payload, ec)
        val qrLeft = (cellW - RoomTagSheetPdf.QR_SIZE) / 2
        val qrTop = RoomTagSheetPdf.QR_TOP.toDouble()
        val module = RoomTagSheetPdf.QR_SIZE / m.width
        g.color = Color(INK, INK, INK)
        for (row in 0 until m.height) for (col in 0 until m.width) {
            if (!m[col, row]) continue
            val x0 = ((qrLeft + col * module) * scale)
            val y0 = ((qrTop + row * module) * scale)
            g.fill(java.awt.geom.Rectangle2D.Double(x0, y0, module * scale + 0.15, module * scale + 0.15))
        }
        val cx = cellW / 2 * scale
        g.font = Font(Font.SANS_SERIF, Font.BOLD, (18 * scale).toInt())
        val name = "Bedroom 2"
        g.drawString(name, (cx - g.fontMetrics.stringWidth(name) / 2).toFloat(), ((qrTop + RoomTagSheetPdf.QR_SIZE + 26) * scale).toFloat())
        g.font = Font(Font.MONOSPACED, Font.PLAIN, (8.5 * scale).toInt())
        g.color = Color(70, 70, 70)
        g.drawString(payload, (cx - g.fontMetrics.stringWidth(payload) / 2).toFloat(), ((qrTop + RoomTagSheetPdf.QR_SIZE + 42) * scale).toFloat())

        if (occlusion > 0) {
            // A fingertip pressed over one side of the code, covering [occlusion] of its area.
            val q = RoomTagSheetPdf.QR_SIZE * scale
            val depth = occlusion * q / FINGER_FRACTION
            val fw = q * FINGER_FRACTION
            val ox = qrLeft * scale
            val oy = qrTop * scale
            val along = q * occlusionAlong
            g.color = Color(FINGER, FINGER, FINGER)
            val shape = when (occlusionSide % 4) {
                0 -> java.awt.geom.RoundRectangle2D.Double(ox - fw, oy + along, fw + depth, fw, fw, fw) // from the left
                1 -> java.awt.geom.RoundRectangle2D.Double(ox + q - depth, oy + along, depth + fw, fw, fw, fw) // right
                2 -> java.awt.geom.RoundRectangle2D.Double(ox + along, oy + q - depth, fw, depth + fw, fw, fw) // bottom
                else -> java.awt.geom.RoundRectangle2D.Double(ox + along, oy - fw, fw, fw + depth, fw, fw) // top
            }
            g.fill(shape)
        }
        g.dispose()
        val qrCx = (qrLeft + RoomTagSheetPdf.QR_SIZE / 2) * pt
        val qrCy = (qrTop + RoomTagSheetPdf.QR_SIZE / 2) * pt
        return Texture(img, scale / pt, cellW * pt, cellH * pt, qrCx, qrCy)
    }

    /** A wall with a door frame beside the tag, plus whatever clutter the scene asks for. */
    private fun background(width: Int, height: Int, rnd: Random): FloatArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val wallTone = rnd.nextInt(150, 200)
        g.color = Color(wallTone, wallTone, wallTone)
        g.fillRect(0, 0, width, height)
        val frameX = if (rnd.nextBoolean()) rnd.nextInt(0, width / 5) else rnd.nextInt(width * 4 / 5, width)
        val wood = rnd.nextInt(60, 110)
        g.color = Color(wood, wood, wood)
        g.fillRect(frameX - 40, 0, 80, height)

        fun text(x: Int, y: Int) {
            g.color = Color(40, 40, 40)
            g.font = Font(Font.SANS_SERIF, Font.PLAIN, rnd.nextInt(12, 22))
            g.drawString("FLAT 1204  B-WING  NO PARKING  ${rnd.nextInt(1000, 9999)}", x, y)
        }

        fun qr(text: String, size: Int, x: Int, y: Int) {
            val m = QrCodes.encode(text)
            val quiet = size / 6
            g.color = Color(PAPER, PAPER, PAPER)
            g.fillRect(x - quiet, y - quiet, size + 2 * quiet, size + 2 * quiet)
            g.color = Color(INK, INK, INK)
            val mod = size.toDouble() / m.width
            for (row in 0 until m.height) for (col in 0 until m.width) if (m[col, row]) {
                g.fill(java.awt.geom.Rectangle2D.Double(x + col * mod, y + row * mod, mod + 0.1, mod + 0.1))
            }
        }

        // Clutter sits away from the centre, where the tag is aimed.
        fun corner(size: Int): Pair<Int, Int> {
            val left = rnd.nextBoolean()
            val topSide = rnd.nextBoolean()
            val x = if (left) rnd.nextInt(16, 60) else width - size - rnd.nextInt(16, 60)
            val y = if (topSide) rnd.nextInt(16, 50) else height - size - rnd.nextInt(16, 50)
            return x to y
        }
        when (clutter) {
            Clutter.NONE -> {}
            Clutter.TEXT -> repeat(4) { text(rnd.nextInt(10, width / 2), rnd.nextInt(20, height - 10)) }
            Clutter.ONE_FOREIGN_QR -> {
                val s = rnd.nextInt(70, 130)
                val (x, y) = corner(s)
                qr("https://example.com/offer?id=${rnd.nextInt(100000)}", s, x, y)
            }
            Clutter.TWO_FOREIGN_QR_AND_TEXT -> {
                repeat(3) { text(rnd.nextInt(10, width / 2), rnd.nextInt(20, height - 10)) }
                val s1 = rnd.nextInt(60, 110)
                val (x1, y1) = corner(s1)
                qr("upi://pay?pa=shop${rnd.nextInt(1000)}@bank&am=${rnd.nextInt(999)}", s1, x1, y1)
                val s2 = rnd.nextInt(60, 110)
                val x2 = if (x1 < width / 2) width - s2 - 30 else 30
                val y2 = if (y1 < height / 2) height - s2 - 30 else 30
                qr("WIFI:S:Flat1204;T:WPA;P:${rnd.nextInt(100000000)};;", s2, x2, y2)
            }
            Clutter.OTHER_ROOM_TAG -> {
                val s = rnd.nextInt(70, 120)
                val (x, y) = corner(s)
                qr(otherTag ?: error("OTHER_ROOM_TAG needs otherTag"), s, x, y)
            }
        }
        g.dispose()
        val raster = img.raster
        return FloatArray(width * height) { i -> raster.getSample(i % width, i / width, 0) / 255f }
    }

    private class Texture(val img: BufferedImage, val pxPerMm: Double, val wMm: Double, val hMm: Double, val qrCx: Double, val qrCy: Double) {
        private val w = img.width
        private val h = img.height
        private val data = FloatArray(w * h).also { a ->
            val r = img.raster
            for (y in 0 until h) for (x in 0 until w) a[y * w + x] = r.getSample(x, y, 0) / 255f
        }

        /** Bilinear albedo at a paper position in mm. */
        fun at(uMm: Double, vMm: Double): Double {
            val x = (uMm * pxPerMm - 0.5).coerceIn(0.0, w - 1.001)
            val y = (vMm * pxPerMm - 0.5).coerceIn(0.0, h - 1.001)
            val x0 = x.toInt()
            val y0 = y.toInt()
            val fx = x - x0
            val fy = y - y0
            val i = y0 * w + x0
            val a = data[i] * (1 - fx) + data[i + 1] * fx
            val b = data[i + w] * (1 - fx) + data[i + w + 1] * fx
            return a * (1 - fy) + b * fy
        }
    }

    companion object {
        /** The QR's printed side, 150 pt. */
        val QR_MM = RoomTagSheetPdf.QR_SIZE * 25.4 / 72
        private const val PAPER = 232
        private const val INK = 28
        private const val FINGER = 120
        private const val FINGER_FRACTION = 0.3

        /** Standard normal draw (Box-Muller), since kotlin.random has none. */
        fun gaussian(r: Random): Double {
            val u = 1.0 - r.nextDouble()
            return sqrt(-2.0 * kotlin.math.ln(u)) * cos(2 * PI * r.nextDouble())
        }

        /** Row-major 3x3 rotation, Ry(tilt) * Rx(pitch) * Rz(roll). */
        fun rotation(tiltDeg: Double, pitchDeg: Double, rollDeg: Double): DoubleArray {
            val (a, b, cc) = Triple(tiltDeg * PI / 180, pitchDeg * PI / 180, rollDeg * PI / 180)
            val ry = doubleArrayOf(cos(a), 0.0, sin(a), 0.0, 1.0, 0.0, -sin(a), 0.0, cos(a))
            val rx = doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(b), -sin(b), 0.0, sin(b), cos(b))
            val rz = doubleArrayOf(cos(cc), -sin(cc), 0.0, sin(cc), cos(cc), 0.0, 0.0, 0.0, 1.0)
            return mul(mul(ry, rx), rz)
        }

        private fun mul(p: DoubleArray, q: DoubleArray) = DoubleArray(9) { k ->
            val i = k / 3
            val j = k % 3
            p[i * 3] * q[j] + p[i * 3 + 1] * q[3 + j] + p[i * 3 + 2] * q[6 + j]
        }

        fun gaussianBlur(src: FloatArray, w: Int, h: Int, sigma: Double): FloatArray {
            val r = ceil(sigma * 3).toInt()
            val k = FloatArray(2 * r + 1) { i -> exp(-((i - r) * (i - r)) / (2 * sigma * sigma)).toFloat() }
            val s = k.sum()
            for (i in k.indices) k[i] /= s
            val tmp = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var acc = 0f
                for (i in -r..r) acc += k[i + r] * src[y * w + (x + i).coerceIn(0, w - 1)]
                tmp[y * w + x] = acc
            }
            val out = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var acc = 0f
                for (i in -r..r) acc += k[i + r] * tmp[(y + i).coerceIn(0, h - 1) * w + x]
                out[y * w + x] = acc
            }
            return out
        }

        fun motionBlur(src: FloatArray, w: Int, h: Int, length: Double, angleDeg: Double): FloatArray {
            val steps = max(2, ceil(length * 2).toInt())
            val ux = cos(angleDeg * PI / 180)
            val uy = sin(angleDeg * PI / 180)
            val out = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var acc = 0f
                for (s in 0 until steps) {
                    val t = (s.toDouble() / (steps - 1) - 0.5) * length
                    val sx = (x + ux * t).roundToInt().coerceIn(0, w - 1)
                    val sy = (y + uy * t).roundToInt().coerceIn(0, h - 1)
                    acc += src[sy * w + sx]
                }
                out[y * w + x] = acc / steps
            }
            return out
        }

        /** Round-trips the frame through JPEG in place. */
        fun jpeg(luma: ByteArray, stride: Int, w: Int, h: Int, quality: Int) {
            val img = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
            val raster = img.raster
            for (y in 0 until h) for (x in 0 until w) raster.setSample(x, y, 0, luma[y * stride + x].toInt() and 0xFF)
            val bytes = ByteArrayOutputStream()
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            ImageIO.createImageOutputStream(bytes).use { out ->
                writer.output = out
                val param = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality / 100f
                }
                writer.write(null, IIOImage(img, null, null), param)
            }
            writer.dispose()
            val back = ImageIO.read(ByteArrayInputStream(bytes.toByteArray())).raster
            for (y in 0 until h) for (x in 0 until w) luma[y * stride + x] = back.getSample(x, y, 0).toByte()
        }
    }
}
