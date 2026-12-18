package com.gharparakh.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Moves rough corners of a card or marker onto its real edges, to a fraction of a pixel.
 *
 * Along the middle 70 % of each side (a card's rounded corners are left out) the luma profile
 * across the side is sampled, and the edge is the strongest step of the side's majority
 * polarity, located to sub-pixel precision with a parabola through the gradient peak. A robust
 * line is fitted to each side's edge points, and the corners are where adjacent lines meet. So
 * a corner tapped a few pixels off, or one found by [MarkerDetector] to the nearest pixel, is
 * taken from the whole length of both edges instead of from one point.
 *
 * The edge steps also give the photo's blur: an edge of contrast C blurred by a Gaussian of
 * sigma s has a peak gradient of C / (s * sqrt(2 pi)).
 *
 * Returns null when the edges are not clear enough to trust; the caller keeps the corners it had.
 * Behaviour on real cards (printed borders, glossy glare) is UNVERIFIED.
 */
object EdgeRefine {
    data class Result(
        /** TL, TR, BR, BL as [MarkerDetector.order] gives them. */
        val corners: List<Pt>,
        /** Gaussian blur of the edges in photo pixels, median over all sides. */
        val blurPx: Double,
        /** RMS distance of the kept edge points from their fitted lines, in photo pixels. */
        val rmsPx: Double,
    )

    /** Minimum gradient at an edge, in grey levels per pixel. */
    const val MIN_GRADIENT = 3.0

    /** Two passes: a wide search from the rough corners, then a narrow one along the fitted edges. */
    fun refine(luma: FloatArray, w: Int, h: Int, approx: List<Pt>, searchPx: Double = 12.0): Result? {
        val first = refineOnce(luma, w, h, approx, searchPx) ?: return null
        return refineOnce(luma, w, h, first.corners, 3.0) ?: first
    }

    fun refineOnce(luma: FloatArray, w: Int, h: Int, approx: List<Pt>, searchPx: Double, inset: Double = 0.15): Result? {
        if (approx.size != 4) return null
        val q = MarkerDetector.order(approx)
        val step = 0.5
        val k = (searchPx / step).toInt()
        val prof = DoubleArray(2 * k + 1)
        val grad = DoubleArray(2 * k + 1)
        val lines = ArrayList<DoubleArray>(4)
        val sigmas = ArrayList<Double>()
        var sq = 0.0; var nIn = 0
        for (side in 0 until 4) {
            val p0 = q[side]; val p1 = q[(side + 1) % 4]
            val len = p0.dist(p1)
            if (len < 16) return null
            val tx = (p1.x - p0.x) / len; val ty = (p1.y - p0.y) / len
            val nx = -ty; val ny = tx
            val m = max(8, (len * (1 - 2 * inset) / 2).toInt())
            // Per sample: base point, the gradient profile, and the sample's contrast.
            val bases = ArrayList<Pt>(m)
            val grads = ArrayList<DoubleArray>(m)
            val contrasts = ArrayList<Double>(m)
            sample@ for (j in 0 until m) {
                val s = inset + (1 - 2 * inset) * j / (m - 1)
                val bx = p0.x + s * (p1.x - p0.x); val by = p0.y + s * (p1.y - p0.y)
                for (t in -k..k) {
                    val v = bilinear(luma, w, h, bx + nx * t * step, by + ny * t * step) ?: continue@sample
                    prof[t + k] = v
                }
                for (t in 1 until 2 * k) grad[t] = (prof[t + 1] - prof[t - 1]) / (2 * step)
                grad[0] = 0.0; grad[2 * k] = 0.0
                bases += Pt(bx, by); grads += grad.copyOf()
                contrasts += (prof[2 * k] + prof[2 * k - 1] + prof[2 * k - 2]) / 3 - (prof[0] + prof[1] + prof[2]) / 3
            }
            if (bases.size < 6) return null
            // Polarity of the side: the sign of the strongest step in most samples.
            var vote = 0
            for (g in grads) { val i = g.indices.maxBy { abs(g[it]) }; vote += if (g[i] > 0) 1 else -1 }
            val pol = if (vote >= 0) 1.0 else -1.0
            val pts = ArrayList<Pt>()
            for ((idx, g) in grads.withIndex()) {
                var bi = 1
                for (t in 1 until 2 * k) if (pol * g[t] > pol * g[bi]) bi = t
                val peak = pol * g[bi]
                if (peak < MIN_GRADIENT || bi <= 1 || bi >= 2 * k - 1) continue
                val a = pol * g[bi - 1]; val c = pol * g[bi + 1]
                val den = a - 2 * peak + c
                val delta = if (den < 0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
                val d = (bi - k + delta) * step
                pts += Pt(bases[idx].x + nx * d, bases[idx].y + ny * d)
                // Blur only from steps well inside the window, where both plateaus were sampled.
                val cst = pol * contrasts[idx]
                if (abs(d) < searchPx / 2 && cst > 4 * MIN_GRADIENT) sigmas += cst / (peak * sqrt(2 * Math.PI))
            }
            val fit = robustLine(pts, max(6, bases.size / 3)) ?: return null
            lines += fit.first
            sq += fit.second * fit.second * fit.third; nIn += fit.third
        }
        val corners = List(4) { i -> intersect(lines[(i + 3) % 4], lines[i]) ?: return null }
        for (i in 0 until 4) if (corners[i].dist(q[i]) > 1.5 * searchPx + 2) return null
        if (!PlaneScale.isUsableOutline(corners)) return null
        val blur = if (sigmas.isEmpty()) Double.NaN else sigmas.sorted()[sigmas.size / 2]
        return Result(corners, blur, sqrt(sq / max(1, nIn)))
    }

    /**
     * Total-least-squares line through [pts], refitted twice without points further than
     * max(1 px, 3 robust sigmas). Returns (a, b, c) with a x + b y + c = 0 and a^2 + b^2 = 1,
     * the RMS residual of the kept points, and how many were kept; null if fewer than [minPts].
     */
    fun robustLine(pts: List<Pt>, minPts: Int): Triple<DoubleArray, Double, Int>? {
        var kept = pts
        var line: DoubleArray? = null
        repeat(3) {
            if (kept.size < minPts) return null
            val l = tls(kept)
            line = l
            val res = pts.map { abs(l[0] * it.x + l[1] * it.y + l[2]) }
            val mad = res.sorted()[res.size / 2] * 1.4826
            val cut = max(1.0, 3 * mad)
            kept = pts.filterIndexed { i, _ -> res[i] <= cut }
        }
        if (kept.size < minPts) return null
        val l = tls(kept)
        val rms = sqrt(kept.sumOf { val r = l[0] * it.x + l[1] * it.y + l[2]; r * r } / kept.size)
        return Triple(l, rms, kept.size)
    }

    private fun tls(pts: List<Pt>): DoubleArray {
        val mx = pts.sumOf { it.x } / pts.size; val my = pts.sumOf { it.y } / pts.size
        var sxx = 0.0; var sxy = 0.0; var syy = 0.0
        for (p in pts) { val dx = p.x - mx; val dy = p.y - my; sxx += dx * dx; sxy += dx * dy; syy += dy * dy }
        // Direction of largest spread; the normal is perpendicular to it.
        val theta = 0.5 * atan2(2 * sxy, sxx - syy)
        val a = -sin(theta); val b = cos(theta)
        return doubleArrayOf(a, b, -(a * mx + b * my))
    }

    private fun intersect(l1: DoubleArray, l2: DoubleArray): Pt? {
        val det = l1[0] * l2[1] - l2[0] * l1[1]
        if (abs(det) < 1e-9) return null
        return Pt((l1[1] * l2[2] - l2[1] * l1[2]) / det, (l2[0] * l1[2] - l1[0] * l2[2]) / det)
    }

    /** Bilinear luma at a photo point, with pixel centres at integer + 0.5; null outside the photo. */
    fun bilinear(luma: FloatArray, w: Int, h: Int, x: Double, y: Double): Double? {
        val fx = x - 0.5; val fy = y - 0.5
        if (fx < 0 || fy < 0 || fx > w - 1.0 || fy > h - 1.0) return null
        val x0 = min(floor(fx).toInt(), w - 2); val y0 = min(floor(fy).toInt(), h - 2)
        val ax = fx - x0; val ay = fy - y0
        val i = y0 * w + x0
        return (luma[i] * (1 - ax) + luma[i + 1] * ax) * (1 - ay) + (luma[i + w] * (1 - ax) + luma[i + w + 1] * ax) * ay
    }
}
