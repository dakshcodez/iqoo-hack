package com.gharparakh.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds our printed scale marker, a solid black square (ScaleReference.MARKER_50), in a photo,
 * so the user does not have to tap its corners. Pure Kotlin, no OpenCV:
 *
 * 1. Work on a copy downscaled to at most [WORK_SIDE] px on the long side.
 * 2. Otsu threshold; dark connected regions (4-connected) are candidates.
 * 3. For each region, take its extreme pixels along 8 directions and keep the 4 that span the
 *    largest quadrilateral. A real marker fills that quadrilateral almost completely; cracks,
 *    shadows and grout lines do not.
 * 4. Refine each corner at full resolution as the extreme dark pixel near it, along the same
 *    direction, so the corner error is about a pixel, not the downscale factor.
 *
 * The bank card is not detected (its print varies); it stays a tap-the-corners reference.
 * Detection rate on real photos is UNVERIFIED until tested on the iQOO.
 */
object MarkerDetector {
    const val WORK_SIDE = 800

    /** Minimum gap between the dark and light class means, in 0..255 luma. */
    const val MIN_CONTRAST = 60.0

    /** Corners in photo pixels, ordered TL, TR, BR, BL, and how completely the region fills them (0..1). */
    data class Found(val corners: List<Pt>, val fill: Double, val threshold: Float)

    fun find(
        luma: FloatArray,
        w: Int,
        h: Int,
        minAreaFraction: Double = 0.0004,
        maxAreaFraction: Double = 0.25,
        minFill: Double = 0.88,
    ): Found? {
        val f = max(1, ceil(max(w, h) / WORK_SIDE.toDouble()).toInt())
        val sw = w / f
        val sh = h / f
        if (sw < 16 || sh < 16) return null
        val small = FloatArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var s = 0f
            for (yy in 0 until f) for (xx in 0 until f) s += luma[(y * f + yy) * w + x * f + xx]
            small[y * sw + x] = s / (f * f)
        }
        val thr = otsu(small)
        // A black print on a wall gives two well-separated grey levels; noise alone does not.
        var dSum = 0.0; var dN = 0; var lSum = 0.0; var lN = 0
        for (v in small) if (v < thr) { dSum += v; dN++ } else { lSum += v; lN++ }
        if (dN == 0 || lN == 0 || lSum / lN - dSum / dN < MIN_CONTRAST) return null
        val dark = BooleanArray(small.size) { small[it] < thr }
        val label = IntArray(small.size) { -1 }
        val stack = IntArray(small.size)
        val total = sw * sh
        var best: Found? = null
        var bestArea = 0.0
        var next = 0
        for (start in 0 until total) {
            if (!dark[start] || label[start] >= 0) continue
            // Flood fill one region, remembering its pixels' extremes along 8 directions.
            val ext = IntArray(8) { start }
            val extVal = DoubleArray(8) { Double.NEGATIVE_INFINITY }
            var count = 0
            var sp = 0
            stack[sp++] = start
            label[start] = next
            var touchesEdge = false
            while (sp > 0) {
                val p = stack[--sp]
                count++
                val x = p % sw
                val y = p / sw
                if (x == 0 || y == 0 || x == sw - 1 || y == sh - 1) touchesEdge = true
                for (k in 0 until 8) {
                    val v = x * DIR_X[k] + y * DIR_Y[k]
                    if (v > extVal[k]) { extVal[k] = v; ext[k] = p }
                }
                if (x > 0) push(p - 1, dark, label, next, stack, sp).also { sp = it }
                if (x < sw - 1) push(p + 1, dark, label, next, stack, sp).also { sp = it }
                if (y > 0) push(p - sw, dark, label, next, stack, sp).also { sp = it }
                if (y < sh - 1) push(p + sw, dark, label, next, stack, sp).also { sp = it }
            }
            next++
            val frac = count.toDouble() / total
            if (touchesEdge || frac < minAreaFraction || frac > maxAreaFraction) continue
            val pts = ext.map { Pt(it % sw + 0.5, it / sw + 0.5) }
            val (quadIdx, area) = bestQuad(pts) ?: continue
            if (area <= 0) continue
            val fill = count / area
            if (fill < minFill || fill > 1.15) continue
            val quad = quadIdx.map { pts[it] }
            val sides = (0 until 4).map { quad[it].dist(quad[(it + 1) % 4]) }
            if (sides.min() / sides.max() < 0.35) continue
            if (area > bestArea) {
                bestArea = area
                val refined = quadIdx.map { i -> refine(luma, w, h, thr, Pt(pts[i].x * f, pts[i].y * f), i, f) }
                best = Found(order(refined), fill.coerceAtMost(1.0), thr)
            }
        }
        return best
    }

    private fun push(q: Int, dark: BooleanArray, label: IntArray, id: Int, stack: IntArray, sp: Int): Int {
        if (!dark[q] || label[q] >= 0) return sp
        label[q] = id
        stack[sp] = q
        return sp + 1
    }

    /** The 4 of the 8 extreme points (taken in angular order) that enclose the largest area. */
    private fun bestQuad(pts: List<Pt>): Pair<List<Int>, Double>? {
        var best: List<Int>? = null
        var bestArea = 0.0
        for (a in 0 until 8) for (b in a + 1 until 8) for (c in b + 1 until 8) for (d in c + 1 until 8) {
            val idx = listOf(a, b, c, d)
            val area = abs(shoelace(idx.map { pts[it] }))
            if (area > bestArea) { bestArea = area; best = idx }
        }
        return best?.let { it to bestArea }
    }

    private fun shoelace(q: List<Pt>): Double {
        var s = 0.0
        for (i in q.indices) {
            val a = q[i]
            val b = q[(i + 1) % q.size]
            s += a.x * b.y - b.x * a.y
        }
        return s / 2
    }

    /** Extreme dark pixel along direction [k] within a small window around [p], at full resolution. */
    private fun refine(luma: FloatArray, w: Int, h: Int, thr: Float, p: Pt, k: Int, f: Int): Pt {
        val r = 2 * f + 2
        val cx = p.x.roundToInt()
        val cy = p.y.roundToInt()
        var bx = p.x
        var by = p.y
        var bv = Double.NEGATIVE_INFINITY
        for (y in max(0, cy - r)..min(h - 1, cy + r)) for (x in max(0, cx - r)..min(w - 1, cx + r)) {
            if (luma[y * w + x] >= thr) continue
            val v = x * DIR_X[k] + y * DIR_Y[k]
            if (v > bv) { bv = v; bx = x + 0.5; by = y + 0.5 }
        }
        return Pt(bx, by)
    }

    /** TL, TR, BR, BL: clockwise on screen (y down), starting from the corner nearest the top-left. */
    fun order(q: List<Pt>): List<Pt> {
        val cx = q.sumOf { it.x } / q.size
        val cy = q.sumOf { it.y } / q.size
        val cw = q.sortedBy { atan2(it.y - cy, it.x - cx) }
        val start = cw.indices.minBy { cw[it].x + cw[it].y }
        return List(4) { cw[(start + it) % 4] }
    }

    /** Otsu's threshold on 0..255 luma. */
    fun otsu(v: FloatArray): Float {
        val hist = IntArray(256)
        for (x in v) hist[x.roundToInt().coerceIn(0, 255)]++
        val n = v.size.toDouble()
        var sumAll = 0.0
        for (i in 0 until 256) sumAll += i * hist[i].toDouble()
        var wB = 0.0
        var sumB = 0.0
        var bestT = 127
        var bestVar = -1.0
        for (t in 0 until 256) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = n - wB
            if (wF == 0.0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > bestVar) { bestVar = between; bestT = t }
        }
        return bestT + 0.5f
    }

    private val DIR_X = DoubleArray(8) { cos(it * Math.PI / 4) }
    private val DIR_Y = DoubleArray(8) { sin(it * Math.PI / 4) }
}
