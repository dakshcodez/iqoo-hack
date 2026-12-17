package com.gharparakh.geo

import kotlin.math.abs
import kotlin.math.hypot

data class Pt(val x: Double, val y: Double) {
    fun dist(o: Pt) = hypot(x - o.x, y - o.y)
}

/**
 * 3x3 projective transform from four point pairs (direct linear transform with h33 = 1).
 * Used to rectify the wall plane from a marker's or card's four corners, so mm per pixel holds
 * across the rectified patch even when the photo was taken at an angle.
 */
class Homography(private val h: DoubleArray) {
    init { require(h.size == 9) }

    fun map(p: Pt): Pt {
        val w = h[6] * p.x + h[7] * p.y + h[8]
        return Pt((h[0] * p.x + h[1] * p.y + h[2]) / w, (h[3] * p.x + h[4] * p.y + h[5]) / w)
    }

    fun inverse(): Homography {
        val a = h
        val det = a[0] * (a[4] * a[8] - a[5] * a[7]) - a[1] * (a[3] * a[8] - a[5] * a[6]) + a[2] * (a[3] * a[7] - a[4] * a[6])
        require(abs(det) > 1e-12) { "singular homography" }
        val inv = doubleArrayOf(
            a[4] * a[8] - a[5] * a[7], a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4],
            a[5] * a[6] - a[3] * a[8], a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5],
            a[3] * a[7] - a[4] * a[6], a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3],
        )
        return Homography(DoubleArray(9) { inv[it] / det })
    }

    companion object {
        /** Maps src[i] to dst[i] for four non-degenerate point pairs. */
        fun fromPoints(src: List<Pt>, dst: List<Pt>): Homography {
            require(src.size == 4 && dst.size == 4)
            val m = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i]; val (u, v) = dst[i]
                m[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                m[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            val sol = solve(m)
            return Homography(DoubleArray(9) { if (it < 8) sol[it] else 1.0 })
        }

        /** Gaussian elimination with partial pivoting on an n x (n+1) augmented matrix. */
        private fun solve(m: Array<DoubleArray>): DoubleArray {
            val n = m.size
            for (col in 0 until n) {
                val pivot = (col until n).maxByOrNull { abs(m[it][col]) }!!
                require(abs(m[pivot][col]) > 1e-12) { "degenerate points (three in a line?)" }
                val t = m[col]; m[col] = m[pivot]; m[pivot] = t
                for (r in 0 until n) if (r != col) {
                    val f = m[r][col] / m[col][col]
                    if (f != 0.0) for (c in col..n) m[r][c] -= f * m[col][c]
                }
            }
            return DoubleArray(n) { m[it][n] / m[it][it] }
        }
    }
}

/** A flat object of known size used as the scale reference, with its corners in order TL, TR, BR, BL. */
enum class ScaleReference(val widthMm: Double, val heightMm: Double, val label: String) {
    /** ISO/IEC 7810 ID-1, the size of a bank or credit card. */
    CARD_ID1(85.60, 53.98, "Bank card (ID-1)"),
    /**
     * Our printed marker, a solid black square 50 mm on a side (docs/print/geo-marker-50mm.svg),
     * found automatically by [MarkerDetector]. The printed size is UNVERIFIED until measured with
     * a ruler; printers often scale by a few percent unless "actual size" is chosen.
     */
    MARKER_50(50.0, 50.0, "Printed marker 50 mm"),
}
