package com.gharparakh.geo

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Crack width from intensity profiles across the crack, measured around the spot the user
 * tapped (crack-profile-v1).
 *
 * 1. A square patch of the wall around the spot is resampled through the reference's
 *    homography, so it is in true millimetres even if the photo was taken at an angle.
 * 2. A black top-hat (grey closing minus the patch) keeps dark structures narrower than
 *    [CLOSING_MM] and drops plaster shading and lighting gradients. The crack is the strongest
 *    such structure near the spot, grown out to half its depth.
 * 3. At up to [MAX_SECTIONS] points along the crack's centreline, the local direction comes
 *    from the crack's own pixels, and the luma profile perpendicular to it gives the full width
 *    at half depth (FWHM) against the plaster on either side, not against a fixed threshold.
 * 4. Each FWHM is corrected for the photo's blur (measured on the card's edges by [EdgeRefine]),
 *    assuming a crack of uniform darkness blurred by a Gaussian, and the median over the
 *    sections is the width, so one bad section does not move it.
 *
 * The range is calibrated on the synthetic benchmark (CrackWidthBenchmarkTest) to cover about
 * 90 % of its cases, and is UNVERIFIED on real cracks.
 */
object CrackProfile {
    data class Result(
        val estimate: WidthEstimate,
        /** Sections that gave a width. */
        val sections: Int,
        /** Median FWHM before the blur correction, in mm. */
        val fwhmMm: Double,
        /** Wall mm covered by one photo pixel across the crack, at the spot. */
        val mmPerPx: Double,
        /** Blur across the crack in mm (photo blur seen on the wall). */
        val blurMm: Double,
        /** Relative scale error of the reference, carried into the range. */
        val relScaleError: Double,
    ) {
        /** Narrower than one photo pixel: the photo cannot resolve it, and only the range's upper end means much. */
        val belowResolution: Boolean get() = estimate.valueMm < mmPerPx
    }

    /** Widest crack the top-hat keeps whole, in mm. Wider gaps are not cracks this tool should size. */
    const val CLOSING_MM = 7.0
    /** Photo blur used when the card's edges did not give one, in photo pixels (UNVERIFIED). */
    const val DEFAULT_BLUR_PX = 1.0
    /** Minimum depth of the crack below the plaster, in grey levels. */
    const val MIN_DEPTH = 8.0
    const val MAX_SECTIONS = 15
    const val METHOD = "crack-profile-v1"

    /*
     * Range model. The FWHM is taken as uncertain by RANGE_PX photo pixels and the blur by
     * RANGE_BLUR (relative); both are carried through the blur correction, which is steep near the
     * photo's resolution, so a hairline crack gets a wide range and a wide crack a narrow one.
     * RANGE_REL covers what is left in proportion to the width. Calibrated on one set of synthetic
     * scenes and checked on another (docs/validation.md); UNVERIFIED on real cracks.
     */
    const val RANGE_PX = 0.2
    const val RANGE_BLUR = 0.10
    const val RANGE_REL = 0.0

    /**
     * @param a, b the user's taps on the crack's two edges (photo pixels); their midpoint is the spot
     * @param blurPx photo blur from [EdgeRefine], or null to use [DEFAULT_BLUR_PX]
     * @param tapErrorPx how far, in photo pixels, the taps' midpoint may be from the crack; the
     *   crack is looked for within 1.25 times this of the midpoint
     */
    fun measure(
        scale: PlaneScale, a: Pt, b: Pt, luma: FloatArray, w: Int, h: Int, blurPx: Double? = null, tapErrorPx: Double = 8.0,
    ): Result? {
        val mid = Pt((a.x + b.x) / 2, (a.y + b.y) / 2)
        val toPhoto = scale.toPlane.inverse()
        val ppmPlane = scale.pxPerMm
        val c0 = scale.toPlane.map(mid).let { Pt(it.x / ppmPlane, it.y / ppmPlane) } // spot on the wall, mm
        fun photoOf(u: Double, v: Double) = toPhoto.map(Pt(u * ppmPlane, v * ppmPlane))
        // K = d(wall mm) / d(photo px) at the spot, from the inverse of the forward Jacobian.
        val e = 0.01
        val p0 = photoOf(c0.x, c0.y); val pu = photoOf(c0.x + e, c0.y); val pv = photoOf(c0.x, c0.y + e)
        val j00 = (pu.x - p0.x) / e; val j01 = (pv.x - p0.x) / e; val j10 = (pu.y - p0.y) / e; val j11 = (pv.y - p0.y) / e
        val det = j00 * j11 - j01 * j10
        if (abs(det) < 1e-12) return null
        val k00 = j11 / det; val k01 = -j01 / det; val k10 = -j10 / det; val k11 = j00 / det
        /** Wall mm per photo pixel across a crack whose normal on the wall is (nx, ny). */
        fun mmPerPxAlong(nx: Double, ny: Double) = hypot(k00 * nx + k10 * ny, k01 * nx + k11 * ny)
        val m = sqrt(abs(k00 * k11 - k01 * k10))
        val sigmaPx = blurPx?.takeIf { it.isFinite() && it > 0 } ?: DEFAULT_BLUR_PX

        // Patch: about 3 samples per photo pixel, wide enough for the taps' error and the closing.
        var ppm = (3.0 / m).coerceIn(4.0, 40.0)
        val searchMm = max(1.0, 1.25 * tapErrorPx * m)
        val halfMm = max(4.0, searchMm + 3.0) + CLOSING_MM / 2 + 1.5
        if (2 * halfMm * ppm > 640) ppm = 640 / (2 * halfMm)
        val n = ceil(2 * halfMm * ppm).toInt()
        val grey = FloatArray(n * n)
        var sum = 0.0; var cnt = 0
        val valid = BooleanArray(n * n)
        for (j in 0 until n) for (i in 0 until n) {
            val p = photoOf(c0.x + (i - n / 2.0) / ppm, c0.y + (j - n / 2.0) / ppm)
            val v = EdgeRefine.bilinear(luma, w, h, p.x, p.y)
            if (v != null) { grey[j * n + i] = v.toFloat(); valid[j * n + i] = true; sum += v; cnt++ }
        }
        if (cnt < n * n / 2) return null
        val fill = (sum / cnt).toFloat()
        for (i in grey.indices) if (!valid[i]) grey[i] = fill

        val s = ((CLOSING_MM * ppm).roundToInt() or 1)
        val closed = minFilter(maxFilter(grey, n, s), n, s)
        val top = FloatArray(n * n) { max(0f, closed[it] - grey[it]) }
        val smooth = box3(top, n)

        // Seed: strongest dark line within the taps' likely error of the spot.
        val rs = searchMm * ppm
        val cc = n / 2.0
        var seed = -1; var peak = 0f
        for (j in 0 until n) for (i in 0 until n) {
            if (hypot(i - cc, j - cc) > rs) continue
            if (smooth[j * n + i] > peak) { peak = smooth[j * n + i]; seed = j * n + i }
        }
        if (seed < 0 || peak < MIN_DEPTH) return null

        // Region at half the seed's depth, connected to the seed.
        val region = BooleanArray(n * n)
        val stack = ArrayDeque<Int>().apply { add(seed) }
        region[seed] = true
        val thr = 0.5f * peak
        while (stack.isNotEmpty()) {
            val p = stack.removeLast()
            val x = p % n; val y = p / n
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx !in 0 until n || yy !in 0 until n) continue
                val q = yy * n + xx
                if (!region[q] && smooth[q] >= thr) { region[q] = true; stack.add(q) }
            }
        }
        val dist = Edt.distanceToBackground(region, n, n)
        val skel = Thinning.zhangSuen(region, n, n)
        val sx = seed % n; val sy = seed / n
        // Half-width near the seed, in patch pixels.
        var hw = 1.0
        val near = max(4.0, 0.6 * ppm)
        for (j in max(0, sy - near.toInt())..min(n - 1, sy + near.toInt())) for (i in max(0, sx - near.toInt())..min(n - 1, sx + near.toInt())) {
            if (region[j * n + i]) hw = max(hw, dist[j * n + i])
        }
        val reach = max(1.5 * ppm, 3 * hw)
        val candidates = (0 until n * n).filter { skel[it] && hypot((it % n - sx).toDouble(), (it / n - sy).toDouble()) <= reach }
        if (candidates.isEmpty()) return null
        val stride = max(1, candidates.size / MAX_SECTIONS)

        val widths = ArrayList<Double>(); val fwhms = ArrayList<Double>(); val mms = ArrayList<Double>(); val blurs = ArrayList<Double>()
        val dirR = 2.5 * hw + 2
        for (ci in candidates.indices step stride) {
            val cidx = candidates[ci]
            val cx = cidx % n; val cy = cidx / n
            // Direction: principal axis of the region's pixels around this point.
            var mx = 0.0; var my = 0.0; var np = 0
            val r = ceil(dirR).toInt()
            for (j in max(0, cy - r)..min(n - 1, cy + r)) for (i in max(0, cx - r)..min(n - 1, cx + r)) {
                if (region[j * n + i] && hypot((i - cx).toDouble(), (j - cy).toDouble()) <= dirR) { mx += i; my += j; np++ }
            }
            if (np < 5) continue
            mx /= np; my /= np
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            for (j in max(0, cy - r)..min(n - 1, cy + r)) for (i in max(0, cx - r)..min(n - 1, cx + r)) {
                if (region[j * n + i] && hypot((i - cx).toDouble(), (j - cy).toDouble()) <= dirR) {
                    val dx = i - mx; val dy = j - my; sxx += dx * dx; sxy += dx * dy; syy += dy * dy
                }
            }
            val theta = 0.5 * kotlin.math.atan2(2 * sxy, sxx - syy)
            // Elongation check: a blob with no direction gives no meaningful cross-section.
            val tr = sxx + syy; val dd = sqrt(max(0.0, (sxx - syy) * (sxx - syy) + 4 * sxy * sxy))
            if (tr <= 0 || (tr + dd) < 1.5 * (tr - dd)) continue
            val nxp = -kotlin.math.sin(theta); val nyp = kotlin.math.cos(theta)
            val mn = mmPerPxAlong(nxp, nyp)
            val sigmaMm = sigmaPx * mn
            val sigmaP = sigmaMm * ppm
            val inner = hw + sigmaP + 1
            val outer = hw + 2.5 * sigmaP + 1
            val L = outer + max(0.8 * ppm, 3 * mn * ppm) + 2
            val st = 0.5
            val kk = (L / st).toInt()
            val prof = DoubleArray(2 * kk + 1)
            var ok = true
            for (t in -kk..kk) {
                val x = cx + nxp * t * st; val y = cy + nyp * t * st
                if (x < 0 || y < 0 || x > n - 1.001 || y > n - 1.001) { ok = false; break }
                prof[t + kk] = bilinearPatch(grey, n, x, y)
            }
            if (!ok) continue
            val sm = DoubleArray(prof.size) { i -> if (i == 0 || i == prof.size - 1) prof[i] else (prof[i - 1] + 2 * prof[i] + prof[i + 1]) / 4 }
            var imin = kk; var vmin = Double.MAX_VALUE
            val flank = ArrayList<Double>()
            for (t in -kk..kk) {
                val d = abs(t * st)
                if (d <= inner && sm[t + kk] < vmin) { vmin = sm[t + kk]; imin = t + kk }
                if (d >= outer) flank += sm[t + kk]
            }
            if (flank.size < 4) continue
            flank.sort()
            val bg = flank[flank.size / 2]
            val depth = bg - vmin
            if (depth < max(MIN_DEPTH * 0.75, 0.25 * peak)) continue
            val half = bg - depth / 2
            var li = imin; while (li > 0 && sm[li] < half) li--
            var ri = imin; while (ri < sm.size - 1 && sm[ri] < half) ri++
            if (sm[li] < half || sm[ri] < half) continue
            val left = li + (half - sm[li]) / (sm[li + 1] - sm[li])
            val right = ri - (half - sm[ri]) / (sm[ri - 1] - sm[ri])
            val fwhm = (right - left) * st / ppm
            fwhms += fwhm
            widths += deblur(fwhm, sigmaMm)
            mms += mn; blurs += sigmaMm
        }
        if (widths.size < 3) return null
        val width = median(widths)
        val fw = median(fwhms); val mn = median(mms); val bl = median(blurs)
        return Result(range(width, fw, bl, mn, scale.relativeScaleError), widths.size, fw, mn, bl, scale.relativeScaleError)
    }

    /**
     * The stated range for a width measured as [fwhm] under blur [blurMm] (both mm), with
     * [mmPerPx] wall mm per photo pixel across the crack. [CrackWidth.NON_PLANAR_FRACTION] is
     * added on top for a crack not quite in the card's plane, which the benchmark does not model.
     */
    fun range(
        width: Double, fwhm: Double, blurMm: Double, mmPerPx: Double, relScaleError: Double,
        rangePx: Double = RANGE_PX, rangeBlur: Double = RANGE_BLUR, rangeRel: Double = RANGE_REL,
        nonPlanar: Double = CrackWidth.NON_PLANAR_FRACTION,
    ): WidthEstimate {
        val rel = rangeRel + relScaleError + nonPlanar
        val dF = rangePx * mmPerPx
        val lo = deblur(fwhm - dF, blurMm * (1 + rangeBlur)) * (1 - rel)
        val hi = deblur(fwhm + dF, blurMm * (1 - rangeBlur)) * (1 + rel)
        return WidthEstimate(width, max(0.0, min(lo, width)), max(hi, width), METHOD)
    }

    /** Box width whose Gaussian-blurred profile has this FWHM; 0 if the FWHM is no wider than the blur alone. */
    fun deblur(fwhm: Double, sigma: Double): Double {
        if (fwhm <= 0) return 0.0
        if (sigma <= 0) return fwhm
        if (fwhm <= fwhmOf(0.0, sigma)) return 0.0
        var lo = 0.0; var hi = fwhm
        repeat(50) { val mid = (lo + hi) / 2; if (fwhmOf(mid, sigma) < fwhm) lo = mid else hi = mid }
        return (lo + hi) / 2
    }

    /** FWHM of a box of width [width] convolved with a Gaussian of [sigma]. */
    fun fwhmOf(width: Double, sigma: Double): Double {
        if (width <= 1e-9 * sigma) return 2 * sqrt(2 * kotlin.math.ln(2.0)) * sigma
        val s2 = sqrt(2.0) * sigma
        fun prof(x: Double) = 0.5 * (erf((x + width / 2) / s2) - erf((x - width / 2) / s2))
        val halfPeak = prof(0.0) / 2
        var lo = 0.0; var hi = width / 2 + 6 * sigma
        repeat(60) { val mid = (lo + hi) / 2; if (prof(mid) > halfPeak) lo = mid else hi = mid }
        return lo + hi
    }

    /** Abramowitz and Stegun 7.1.26, absolute error below 1.5e-7. */
    fun erf(x: Double): Double {
        val t = 1 / (1 + 0.3275911 * abs(x))
        val y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
        return if (x >= 0) y else -y
    }

    private fun median(v: List<Double>) = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    private fun bilinearPatch(g: FloatArray, n: Int, x: Double, y: Double): Double {
        val x0 = min(floor(x).toInt(), n - 2); val y0 = min(floor(y).toInt(), n - 2)
        val ax = x - x0; val ay = y - y0
        val i = y0 * n + x0
        return (g[i] * (1 - ax) + g[i + 1] * ax) * (1 - ay) + (g[i + n] * (1 - ax) + g[i + n + 1] * ax) * ay
    }

    private fun box3(src: FloatArray, n: Int): FloatArray = FloatArray(n * n) { idx ->
        val x = idx % n; val y = idx / n
        var s = 0f; var c = 0
        for (dy in -1..1) for (dx in -1..1) {
            val xx = x + dx; val yy = y + dy
            if (xx in 0 until n && yy in 0 until n) { s += src[yy * n + xx]; c++ }
        }
        s / c
    }

    /** Square max filter of odd size [s] (separable, edges clamped). */
    fun maxFilter(src: FloatArray, n: Int, s: Int) = rankFilter(src, n, s, true)

    fun minFilter(src: FloatArray, n: Int, s: Int) = rankFilter(src, n, s, false)

    private fun rankFilter(src: FloatArray, n: Int, s: Int, isMax: Boolean): FloatArray {
        val r = s / 2
        val tmp = FloatArray(n * n); val out = FloatArray(n * n)
        val line = FloatArray(n)
        // van Herk / Gil-Werman would be O(n) per line; a sliding deque does the same here.
        fun pass(get: (Int) -> Float, put: (Int, Float) -> Unit) {
            for (i in 0 until n) line[i] = get(i)
            val dq = IntArray(n); var head = 0; var tail = 0
            var next = 0
            for (i in 0 until n) {
                val hiEnd = min(n - 1, i + r)
                while (next <= hiEnd) {
                    val v = line[next]
                    while (tail > head && (if (isMax) line[dq[tail - 1]] <= v else line[dq[tail - 1]] >= v)) tail--
                    dq[tail++] = next; next++
                }
                while (dq[head] < i - r) head++
                put(i, line[dq[head]])
            }
        }
        for (y in 0 until n) pass({ src[y * n + it] }, { i, v -> tmp[y * n + i] = v })
        for (x in 0 until n) pass({ tmp[it * n + x] }, { i, v -> out[i * n + x] = v })
        return out
    }
}
