package com.gharparakh.geo

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A synthetic wall photo for the crack-width benchmark: plaster texture under a lighting
 * gradient, a scale reference (bank card or printed marker) at a random pose, and a crack
 * polyline of known width in the same plane. Rendered through a pinhole camera, supersampled,
 * then blurred, given noise and saved as JPEG, so the app's pipeline sees something like a
 * phone photo. Everything here is synthetic; it says nothing about real walls or phones.
 */
class CrackScene(
    val w: Int,
    val h: Int,
    /** Decoded JPEG luma, 0..255, row-major. */
    val luma: FloatArray,
    val reference: ScaleReference,
    /** True corners of the reference in photo pixels (sharp-corner rectangle), TL TR BR BL in plane order. */
    val corners: List<Pt>,
    /** True crack width in mm. */
    val widthMm: Double,
    /** Photo points on the crack's two edges at the spot the user measures. */
    val edgeA: Pt,
    val edgeB: Pt,
    val tiltDeg: Double,
    /** Reference's long side in photo pixels (average of the two long edges). */
    val refPx: Double,
    val blurPx: Double,
    val noise: Double,
    val jpegQuality: Int,
) {
    /** The same scene without its pixels, to keep in benchmark results. */
    fun withoutPixels() = CrackScene(w, h, FloatArray(0), reference, corners, widthMm, edgeA, edgeB, tiltDeg, refPx, blurPx, noise, jpegQuality)

    companion object {
        const val FOCAL = 1000.0

        fun render(rnd: Random, reference: ScaleReference, w: Int = 1280, h: Int = 960): CrackScene {
            while (true) generate(rnd, reference, w, h)?.let { return it }
        }

        /** One attempt; null if the random pose puts the card or crack out of frame. */
        private fun generate(rnd: Random, reference: ScaleReference, w: Int, h: Int): CrackScene? {
            val refPxTarget = 150 + rnd.nextDouble() * 450
            val tilt = Math.toRadians(rnd.nextDouble() * 45)
            val axis = rnd.nextDouble() * 2 * Math.PI
            val spin = rnd.nextDouble() * 2 * Math.PI
            val widthMm = exp(ln(0.2) + rnd.nextDouble() * (ln(5.0) - ln(0.2)))
            val dist = FOCAL * max(reference.widthMm, reference.heightMm) / refPxTarget
            // Rotation: spin about the plane normal, then tilt about an in-plane axis.
            val r = matMul(axisAngle(cos(axis), sin(axis), 0.0, tilt), axisAngle(0.0, 0.0, 1.0, spin))
            val cx = w / 2.0; val cy = h / 2.0
            val tx = (rnd.nextDouble() - 0.5) * 0.25 * w * dist / FOCAL
            val ty = (rnd.nextDouble() - 0.5) * 0.25 * h * dist / FOCAL
            // Plane (mm, z = 0) to photo: K [r1 r2 t].
            val hm = doubleArrayOf(
                FOCAL * r[0] + cx * r[6], FOCAL * r[1] + cx * r[7], FOCAL * tx + cx * dist,
                FOCAL * r[3] + cy * r[6], FOCAL * r[4] + cy * r[7], FOCAL * ty + cy * dist,
                r[6], r[7], dist,
            )
            val toPhoto = Homography(DoubleArray(9) { hm[it] / dist })
            val toPlane = toPhoto.inverse()

            // Crack: a wandering polyline 40 mm long, its middle 45 to 80 mm from the reference's
            // centre and nowhere within 3 mm of the reference.
            val ang = rnd.nextDouble() * 2 * Math.PI
            val r0 = 45 + rnd.nextDouble() * 35
            val mid = Pt(r0 * cos(ang), r0 * sin(ang))
            var dir = rnd.nextDouble() * 2 * Math.PI
            val fwd = ArrayList<Pt>(); val back = ArrayList<Pt>()
            for ((list, sign) in listOf(fwd to 1.0, back to -1.0)) {
                var p = mid; var d = dir
                for (i in 0 until 10) {
                    d += (rnd.nextDouble() - 0.5) * Math.toRadians(30.0)
                    p = Pt(p.x + sign * 2.0 * cos(d), p.y + sign * 2.0 * sin(d))
                    list += p
                }
            }
            val crack = back.reversed() + listOf(mid) + fwd
            if (crack.any { abs(it.x) < reference.widthMm / 2 + 3 + widthMm && abs(it.y) < reference.heightMm / 2 + 3 + widthMm }) return null
            // Local direction at the measuring spot: the neighbours of the middle vertex.
            val a = crack[9]; val b = crack[11]
            val tl = hypot(b.x - a.x, b.y - a.y)
            val nx = -(b.y - a.y) / tl; val ny = (b.x - a.x) / tl
            val edgeA = toPhoto.map(Pt(mid.x + nx * widthMm / 2, mid.y + ny * widthMm / 2))
            val edgeB = toPhoto.map(Pt(mid.x - nx * widthMm / 2, mid.y - ny * widthMm / 2))

            val hw = reference.widthMm / 2; val hh = reference.heightMm / 2
            val cornersPlane = listOf(Pt(-hw, -hh), Pt(hw, -hh), Pt(hw, hh), Pt(-hw, hh))
            val corners = cornersPlane.map { toPhoto.map(it) }
            val margin = 25.0
            fun inside(p: Pt) = p.x > margin && p.y > margin && p.x < w - margin && p.y < h - margin
            if (!corners.all(::inside) || !crack.all { inside(toPhoto.map(it)) }) return null
            // The plane must face the camera everywhere in frame (no horizon in the picture).
            for (p in listOf(Pt(0.0, 0.0), Pt(w.toDouble(), 0.0), Pt(0.0, h.toDouble()), Pt(w.toDouble(), h.toDouble()))) {
                val q = toPlane.map(p)
                if (!q.x.isFinite() || hm[6] * q.x + hm[7] * q.y + hm[8] <= 0) return null
            }

            val wallBase = 165 + rnd.nextDouble() * 55
            val cardLuma = if (reference == ScaleReference.MARKER_50) 20 + rnd.nextDouble() * 20 else 30 + rnd.nextDouble() * 110
            val crackDark = 0.12 + rnd.nextDouble() * 0.38
            val gx = (rnd.nextDouble() - 0.5) * 0.5; val gy = (rnd.nextDouble() - 0.5) * 0.5
            val seed = rnd.nextInt()
            val cornerR = if (reference == ScaleReference.CARD_ID1) 3.18 else 0.0

            // Photo-space boxes that get 4x4 supersampling (crack and reference); 2x2 elsewhere.
            fun box(ps: List<Pt>, pad: Double) = doubleArrayOf(ps.minOf { it.x } - pad, ps.minOf { it.y } - pad, ps.maxOf { it.x } + pad, ps.maxOf { it.y } + pad)
            val crackPhoto = crack.map { toPhoto.map(it) }
            val crackBox = box(crackPhoto, 12.0)
            val refBox = box(corners, 6.0)
            val crackPlaneBox = box(crack, widthMm + 0.5)

            fun scene(px: Double, py: Double): Double {
                val q = toPlane.map(Pt(px, py))
                val light = 1 + gx * (px - cx) / w + gy * (py - cy) / h - 0.15 * ((px - cx) * (px - cx) + (py - cy) * (py - cy)) / (cx * cx + cy * cy)
                var v = wallBase + 7 * (valueNoise(q.x / 0.8, q.y / 0.8, seed) - 0.5) + 10 * (valueNoise(q.x / 4.0, q.y / 4.0, seed + 1) - 0.5) +
                    6 * (valueNoise(q.x / 15.0, q.y / 15.0, seed + 2) - 0.5)
                if (q.x > crackPlaneBox[0] && q.x < crackPlaneBox[2] && q.y > crackPlaneBox[1] && q.y < crackPlaneBox[3] &&
                    polylineDist(crack, q) < widthMm / 2
                ) v *= crackDark
                if (insideRoundedRect(q.x, q.y, hw, hh, cornerR)) {
                    v = cardLuma
                    // A card has a chip and print; the marker is plain black.
                    if (reference == ScaleReference.CARD_ID1) {
                        if (q.x > -hw + 10 && q.x < -hw + 22 && q.y > -8 && q.y < 2) v = 150.0
                        if (q.y > 12 && q.y < 15 && q.x > -hw + 8 && q.x < hw - 20) v = cardLuma + 60
                    }
                }
                return v * light
            }

            val img = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val fine = (x >= crackBox[0] && x <= crackBox[2] && y >= crackBox[1] && y <= crackBox[3]) ||
                    (x >= refBox[0] && x <= refBox[2] && y >= refBox[1] && y <= refBox[3])
                val n = if (fine) 4 else 2
                var s = 0.0
                for (j in 0 until n) for (i in 0 until n) s += scene(x + (i + 0.5) / n, y + (j + 0.5) / n)
                img[y * w + x] = (s / (n * n)).toFloat()
            }
            val blur = 0.6 + rnd.nextDouble() * 1.0
            val blurred = gaussianBlur(img, w, h, blur)
            val noise = 1.5 + rnd.nextDouble() * 3.5
            for (i in blurred.indices) blurred[i] += (rnd.nextGaussian() * noise).toFloat()
            val quality = 70 + rnd.nextInt(23)
            val decoded = jpegRoundTrip(blurred, w, h, quality)
            val refPx = (corners[0].dist(corners[1]) + corners[3].dist(corners[2])) / 2
            return CrackScene(w, h, decoded, reference, corners, widthMm, edgeA, edgeB, Math.toDegrees(tilt), refPx, blur, noise, quality)
        }

        private fun insideRoundedRect(x: Double, y: Double, hw: Double, hh: Double, r: Double): Boolean {
            val ax = abs(x); val ay = abs(y)
            if (ax > hw || ay > hh) return false
            if (ax <= hw - r || ay <= hh - r) return true
            return hypot(ax - (hw - r), ay - (hh - r)) <= r
        }

        fun polylineDist(pl: List<Pt>, p: Pt): Double {
            var best = Double.MAX_VALUE
            for (i in 0 until pl.size - 1) {
                val a = pl[i]; val b = pl[i + 1]
                val dx = b.x - a.x; val dy = b.y - a.y
                val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                best = min(best, hypot(p.x - a.x - t * dx, p.y - a.y - t * dy))
            }
            return best
        }

        private fun hash(ix: Int, iy: Int, seed: Int): Double {
            var k = ix * 374761393 + iy * 668265263 + seed * 1442695041
            k = (k xor (k ushr 13)) * 1274126177
            k = k xor (k ushr 16)
            return (k and 0xffffff) / 16777216.0
        }

        private fun valueNoise(x: Double, y: Double, seed: Int): Double {
            val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
            var fx = x - x0; var fy = y - y0
            fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy)
            val a = hash(x0, y0, seed); val b = hash(x0 + 1, y0, seed)
            val c = hash(x0, y0 + 1, seed); val d = hash(x0 + 1, y0 + 1, seed)
            return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
        }

        private fun axisAngle(x: Double, y: Double, z: Double, a: Double): DoubleArray {
            val c = cos(a); val s = sin(a); val t = 1 - c
            return doubleArrayOf(
                t * x * x + c, t * x * y - s * z, t * x * z + s * y,
                t * x * y + s * z, t * y * y + c, t * y * z - s * x,
                t * x * z - s * y, t * y * z + s * x, t * z * z + c,
            )
        }

        private fun matMul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
            val r = i / 3; val c = i % 3
            a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }

        fun gaussianBlur(src: FloatArray, w: Int, h: Int, sigma: Double): FloatArray {
            val r = (3 * sigma).roundToInt().coerceAtLeast(1)
            val k = DoubleArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
            val ks = k.sum(); for (i in k.indices) k[i] /= ks
            val tmp = FloatArray(w * h); val out = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0.0
                for (i in -r..r) s += k[i + r] * src[y * w + (x + i).coerceIn(0, w - 1)]
                tmp[y * w + x] = s.toFloat()
            }
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0.0
                for (i in -r..r) s += k[i + r] * tmp[(y + i).coerceIn(0, h - 1) * w + x]
                out[y * w + x] = s.toFloat()
            }
            return out
        }

        private fun jpegRoundTrip(img: FloatArray, w: Int, h: Int, quality: Int): FloatArray {
            val bi = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
            val raster = bi.raster
            for (y in 0 until h) for (x in 0 until w) raster.setSample(x, y, 0, img[y * w + x].roundToInt().coerceIn(0, 255))
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality / 100f }
            val bytes = ByteArrayOutputStream()
            ImageIO.createImageOutputStream(bytes).use { out ->
                writer.output = out
                writer.write(null, IIOImage(bi, null, null), param)
            }
            writer.dispose()
            val back = ImageIO.read(ByteArrayInputStream(bytes.toByteArray())).raster
            return FloatArray(w * h) { back.getSample(it % w, it / w, 0).toFloat() }
        }

        /** Writes the luma as a PNG, for looking at a scene while debugging. */
        fun savePng(s: CrackScene, path: String) {
            val bi = BufferedImage(s.w, s.h, BufferedImage.TYPE_BYTE_GRAY)
            for (i in s.luma.indices) bi.raster.setSample(i % s.w, i / s.w, 0, s.luma[i].roundToInt().coerceIn(0, 255))
            ImageIO.write(bi, "png", java.io.File(path))
        }
    }
}
