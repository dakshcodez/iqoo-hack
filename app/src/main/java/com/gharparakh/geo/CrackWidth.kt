package com.gharparakh.geo

import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A width estimate with its range. Always shown as approximate, never for structural decisions. */
data class WidthEstimate(
    val valueMm: Double,
    val lowMm: Double,
    val highMm: Double,
    val method: String,
)

/**
 * Scale from a reference of known size whose four corners were found (by the marker detector)
 * or tapped (by the user) in the photo, in any order. [orient] puts them in TL, TR, BR, BL order
 * and lays the reference's longer side along the longer edge in the photo, so a card held upright
 * or corners tapped in another order still give the right scale.
 *
 * The rectified plane uses [pxPerMm] pixels per millimetre. The relative scale error combines
 * the corner error ([cornerErrorPx], in photo pixels) over the reference's size in the photo.
 */
class PlaneScale(
    tapped: List<Pt>,
    val reference: ScaleReference,
    val pxPerMm: Double = 10.0,
    val cornerErrorPx: Double = 1.5,
) {
    /** The corners in TL, TR, BR, BL order, with edge 0->1 the one that maps to [ScaleReference.widthMm]. */
    val corners: List<Pt> = orient(tapped, reference)

    init {
        // Any four non-collinear points give a homography, but a crossed, concave or sliver outline
        // gives one that folds or stretches the plane, and the widths come out as confident nonsense.
        require(isUsableOutline(corners)) { "the four corners do not outline a card or marker" }
    }

    /** Photo pixels -> rectified pixels, where the reference's TL corner sits at the origin. */
    val toPlane: Homography = Homography.fromPoints(
        corners,
        listOf(Pt(0.0, 0.0), Pt(reference.widthMm * pxPerMm, 0.0),
            Pt(reference.widthMm * pxPerMm, reference.heightMm * pxPerMm), Pt(0.0, reference.heightMm * pxPerMm)),
    )

    /** Size of the reference's shorter side in photo pixels (average of the two short edges). */
    val referenceShortSidePx: Double = run {
        val w = (corners[0].dist(corners[1]) + corners[3].dist(corners[2])) / 2
        val h = (corners[0].dist(corners[3]) + corners[1].dist(corners[2])) / 2
        min(w, h)
    }

    /** Relative scale uncertainty from corner localisation: two corners per edge. */
    val relativeScaleError: Double = sqrt(2.0) * cornerErrorPx / referenceShortSidePx

    /** Photo mm per pixel near the reference (for the ±1 px term). */
    val mmPerPhotoPx: Double = min(reference.widthMm, reference.heightMm) / referenceShortSidePx

    /** Wall mm per photo pixel at [p], which differs from [mmPerPhotoPx] when the photo is taken at an angle. */
    fun mmPerPhotoPxAt(p: Pt): Double = (distanceMm(p, Pt(p.x + 1, p.y)) + distanceMm(p, Pt(p.x, p.y + 1))) / 2

    fun distanceMm(a: Pt, b: Pt): Double = toPlane.map(a).dist(toPlane.map(b)) / pxPerMm

    companion object {
        /**
         * Corner error for corners found on the image's edges ([EdgeRefine] or [MarkerDetector]).
         * The benchmark's refined corners are far better (docs/validation.md); 1.5 px leaves room
         * for real edges, which are UNVERIFIED.
         */
        const val DETECTED_CORNER_ERROR_PX = 1.5
        /** Corner error for raw finger taps that could not be snapped to edges (UNVERIFIED; the benchmark simulates 3 to 8 px). */
        const val TAPPED_CORNER_ERROR_PX = 6.0

        /** Shortest edge allowed, in photo pixels: at 20 px the corner error alone is about 11 % of the scale. */
        const val MIN_SIDE_PX = 20.0
        /** Each corner's angle must lie in [MIN_CORNER_DEG, 180 - MIN_CORNER_DEG]; a card at a steep angle still passes. */
        const val MIN_CORNER_DEG = 20.0

        /** True if [o] (ordered around its centre) is a convex quadrilateral with no tiny edge or flat corner. */
        fun isUsableOutline(o: List<Pt>): Boolean {
            if (o.size != 4) return false
            var sign = 0.0
            for (i in 0 until 4) {
                val prev = o[(i + 3) % 4]; val p = o[i]; val next = o[(i + 1) % 4]
                val ax = prev.x - p.x; val ay = prev.y - p.y
                val bx = next.x - p.x; val by = next.y - p.y
                val la = hypot(ax, ay); val lb = hypot(bx, by)
                if (la < MIN_SIDE_PX || lb < MIN_SIDE_PX) return false
                val cross = ax * by - ay * bx
                if (cross == 0.0 || (sign != 0.0 && (cross > 0) != (sign > 0))) return false
                sign = cross
                val angle = Math.toDegrees(acos(((ax * bx + ay * by) / (la * lb)).coerceIn(-1.0, 1.0)))
                if (angle < MIN_CORNER_DEG || angle > 180.0 - MIN_CORNER_DEG) return false
            }
            return true
        }

        /**
         * Orders four corners clockwise from the top-left, then rotates the list by one if
         * needed so the edge mapped to the reference's width is the longer pair of edges when the
         * reference is wider than tall (or the shorter pair when it is taller than wide).
         */
        fun orient(corners: List<Pt>, reference: ScaleReference): List<Pt> {
            require(corners.size == 4) { "need four corners, got ${corners.size}" }
            val o = MarkerDetector.order(corners)
            val across = (o[0].dist(o[1]) + o[3].dist(o[2])) / 2
            val down = (o[0].dist(o[3]) + o[1].dist(o[2])) / 2
            val refWide = reference.widthMm >= reference.heightMm
            return if ((across >= down) == refWide) o else List(4) { o[(it + 1) % 4] }
        }
    }
}

object CrackWidth {
    /** Allowance for the crack not being exactly in the reference's plane (UNVERIFIED; set by testing printed lines). */
    const val NON_PLANAR_FRACTION = 0.05

    /** Error of a finger tap in photo pixels when the photo fills the screen (UNVERIFIED; the benchmark simulates 3 to 8 px). */
    const val TAP_ERROR_PX = 6.0

    /**
     * Manual fallback (ARCHITECTURE.md 5.6): the user taps two points across the crack.
     * Range: tap error of [tapErrorPx] photo pixels at each end, at the crack's own scale, plus
     * scale and planarity error. With 2 px the range covered the true width in 39 % of the
     * synthetic benchmark's scenes; see docs/validation.md for the figure with the current value.
     */
    fun twoPoint(scale: PlaneScale, a: Pt, b: Pt, tapErrorPx: Double = TAP_ERROR_PX): WidthEstimate {
        val w = scale.distanceMm(a, b)
        val tap = sqrt(2.0) * tapErrorPx * scale.mmPerPhotoPxAt(Pt((a.x + b.x) / 2, (a.y + b.y) / 2))
        val rel = scale.relativeScaleError + NON_PLANAR_FRACTION
        return WidthEstimate(w, max(0.0, w * (1 - rel) - tap), w * (1 + rel) + tap, "two-point-v2")
    }
}

/** Exact Euclidean distance transform (Felzenszwalb and Huttenlocher), distances in pixels. */
object Edt {
    private const val INF = 1e20

    fun distanceToBackground(mask: BooleanArray, w: Int, h: Int): DoubleArray {
        val f = DoubleArray(w * h) { if (mask[it]) INF else 0.0 }
        val col = DoubleArray(h)
        for (x in 0 until w) {
            for (y in 0 until h) col[y] = f[y * w + x]
            val d = dt1(col)
            for (y in 0 until h) f[y * w + x] = d[y]
        }
        val row = DoubleArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) row[x] = f[y * w + x]
            val d = dt1(row)
            for (x in 0 until w) f[y * w + x] = sqrt(d[x])
        }
        return f
    }

    /** 1-D squared distance transform of sampled function [f]. */
    private fun dt1(f: DoubleArray): DoubleArray {
        val n = f.size
        val d = DoubleArray(n)
        val v = IntArray(n)
        val z = DoubleArray(n + 1)
        var k = 0
        v[0] = 0; z[0] = -INF; z[1] = INF
        for (q in 1 until n) {
            var s: Double
            while (true) {
                s = ((f[q] + q.toDouble() * q) - (f[v[k]] + v[k].toDouble() * v[k])) / (2.0 * q - 2.0 * v[k])
                if (s <= z[k] && k > 0) k-- else break
            }
            if (s <= z[k]) { v[k] = q; z[k] = -INF; z[k + 1] = INF; continue }
            k++
            v[k] = q; z[k] = s; z[k + 1] = INF
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val dq = (q - v[k]).toDouble()
            d[q] = dq * dq + f[v[k]]
        }
        return d
    }
}

/** Zhang-Suen thinning of a binary mask to a one-pixel skeleton. */
object Thinning {
    fun zhangSuen(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val img = mask.copyOf()
        fun at(x: Int, y: Int) = x in 0 until w && y in 0 until h && img[y * w + x]
        var changed = true
        val remove = ArrayList<Int>()
        while (changed) {
            changed = false
            for (pass in 0..1) {
                remove.clear()
                for (y in 0 until h) for (x in 0 until w) {
                    if (!img[y * w + x]) continue
                    val p = booleanArrayOf(at(x, y - 1), at(x + 1, y - 1), at(x + 1, y), at(x + 1, y + 1),
                        at(x, y + 1), at(x - 1, y + 1), at(x - 1, y), at(x - 1, y - 1))
                    val b = p.count { it }
                    if (b < 2 || b > 6) continue
                    var a = 0
                    for (i in 0 until 8) if (!p[i] && p[(i + 1) % 8]) a++
                    if (a != 1) continue
                    val ok = if (pass == 0) !(p[0] && p[2] && p[4]) && !(p[2] && p[4] && p[6])
                    else !(p[0] && p[2] && p[6]) && !(p[0] && p[4] && p[6])
                    if (ok) remove += y * w + x
                }
                if (remove.isNotEmpty()) changed = true
                for (i in remove) img[i] = false
            }
        }
        return img
    }
}
