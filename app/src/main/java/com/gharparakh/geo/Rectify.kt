package com.gharparakh.geo

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Measures crack width automatically around a point the user picked: a square patch of the wall
 * plane is resampled through the reference's homography (so it is in true millimetres even if
 * the photo was taken at an angle), thresholded, cleaned to its largest component and measured
 * with [CrackWidth.fromMask].
 */
object AutoCrackWidth {
    /**
     * @param scale plane scale from the reference corners
     * @param centre photo point the user picked on the crack
     * @param luma photo luma (0..255) at a photo pixel coordinate, for bilinear sampling
     * @param patchMm side of the square patch on the wall, in mm
     * @param pxPerMm resolution of the rectified patch
     */
    fun measure(
        scale: PlaneScale,
        centre: Pt,
        luma: (Int, Int) -> Float,
        photoWidth: Int,
        photoHeight: Int,
        patchMm: Double = 8.0,
        pxPerMm: Double = 20.0,
    ): CrackWidth.MaskWidths? {
        val n = (patchMm * pxPerMm).roundToInt()
        val grey = rectifiedPatch(scale, centre, luma, photoWidth, photoHeight, patchMm, pxPerMm)
        val mask = CrackMask.largestComponent(CrackMask.adaptive(grey, n, n, window = (n / 3) or 1), n, n)
        return CrackWidth.fromMask(mask, n, n, pxPerMm, scale)
    }

    /** Row-major n x n grey patch centred on [centre] in the wall plane. */
    fun rectifiedPatch(
        scale: PlaneScale, centre: Pt, luma: (Int, Int) -> Float, photoWidth: Int, photoHeight: Int,
        patchMm: Double, pxPerMm: Double,
    ): FloatArray {
        val n = (patchMm * pxPerMm).roundToInt()
        val toPhoto = scale.toPlane.inverse()
        val c = scale.toPlane.map(centre) // in plane pixels at scale.pxPerMm
        val step = scale.pxPerMm / pxPerMm // plane pixels per patch pixel
        val half = n / 2.0
        return FloatArray(n * n) { i ->
            val u = c.x + (i % n - half) * step
            val v = c.y + (i / n - half) * step
            val p = toPhoto.map(Pt(u, v))
            bilinear(luma, p.x, p.y, photoWidth, photoHeight)
        }
    }

    private fun bilinear(luma: (Int, Int) -> Float, x: Double, y: Double, w: Int, h: Int): Float {
        val cx = x.coerceIn(0.0, w - 1.001)
        val cy = y.coerceIn(0.0, h - 1.001)
        val x0 = floor(cx).toInt(); val y0 = floor(cy).toInt()
        val fx = (cx - x0).toFloat(); val fy = (cy - y0).toFloat()
        val a = luma(x0, y0); val b = luma(x0 + 1, y0); val c = luma(x0, y0 + 1); val d = luma(x0 + 1, y0 + 1)
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }
}
