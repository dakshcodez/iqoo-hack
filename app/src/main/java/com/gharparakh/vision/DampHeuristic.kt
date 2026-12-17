package com.gharparakh.vision

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * "Possible damp" heuristic, the fallback ARCHITECTURE.md 5.3 allows when there is no damp
 * dataset: a patch of the wall that is clearly darker than the wall around it, smooth (stains
 * are smooth; edges, cracks and objects are not), and neutral-to-warm in colour (grey, yellow,
 * brown water marks rather than saturated objects).
 *
 * This is a colour rule, not a model. Shadows, dirt and paint patches will trigger it, and it
 * misses damp that has not discoloured the wall. Its score is capped at [MAX_SCORE] so the UI
 * never shows it with high confidence, and the label is always "possible damp".
 * All thresholds are UNVERIFIED guesses until tested on real wall photos.
 */
class DampHeuristic(
    /** The frame is split into cells of about this many pixels on a side. */
    val cellsAcross: Int = 24,
    /** A cell is a candidate when its luma is below this fraction of the wall's median luma. */
    val darkerThan: Float = 0.82f,
    /** ...but above this fraction, so black objects and deep shadows are ignored. */
    val notDarkerThan: Float = 0.35f,
    /** Max luma standard deviation inside a candidate cell. */
    val maxCellStd: Float = 14f,
    /** Max chroma distance from neutral (0..~180) for a candidate. */
    val maxChroma: Float = 45f,
    /** Candidate patches must cover at least this many cells... */
    val minCells: Int = 6,
    /** ...and at most this fraction of the frame (a whole dark frame is lighting, not damp). */
    val maxFrameFraction: Float = 0.5f,
    /**
     * A stain sits on a plain wall: at least this fraction of the cells bordering the patch must
     * look like plain wall (near the wall's brightness, low texture). Furniture, shelves and
     * floors are bordered by clutter and fail this. Patches touching the frame edge are skipped,
     * since their surroundings cannot be checked; the user centres the patch instead.
     */
    val minPlainBorder: Float = 0.7f,
    /** How far from the wall's median luma a border cell may be and still count as plain wall. */
    val plainTolerance: Float = 0.15f,
) {
    fun detect(img: ArgbImage): List<Detection> {
        val cell = max(2, min(img.width, img.height) / cellsAcross)
        val cols = img.width / cell
        val rows = img.height / cell
        if (cols < 2 || rows < 2) return emptyList()
        val mean = FloatArray(rows * cols)
        val std = FloatArray(rows * cols)
        val chroma = FloatArray(rows * cols)
        val warm = BooleanArray(rows * cols)
        for (r in 0 until rows) for (c in 0 until cols) {
            var s = 0.0; var s2 = 0.0; var sr = 0.0; var sg = 0.0; var sb = 0.0; var n = 0
            for (y in r * cell until (r + 1) * cell step 2) for (x in c * cell until (c + 1) * cell step 2) {
                val p = img.pixels[y * img.width + x]
                val l = ArgbImage.luma(p)
                s += l; s2 += l * l; n++
                sr += ArgbImage.r(p); sg += ArgbImage.g(p); sb += ArgbImage.b(p)
            }
            val i = r * cols + c
            mean[i] = (s / n).toFloat()
            std[i] = sqrt(max(0.0, s2 / n - (s / n) * (s / n))).toFloat()
            val mr = sr / n; val mg = sg / n; val mb = sb / n
            val m = (mr + mg + mb) / 3
            chroma[i] = sqrt(((mr - m) * (mr - m) + (mg - m) * (mg - m) + (mb - m) * (mb - m))).toFloat()
            warm[i] = mr + 4 >= mb // red/yellow/brown tint or neutral, not blue
        }
        val wall = mean.sortedArray()[mean.size / 2]
        if (wall < 40f) return emptyList() // too dark to judge; the UI suggests the torch instead
        val candidate = BooleanArray(rows * cols) { i ->
            mean[i] < wall * darkerThan && mean[i] > wall * notDarkerThan &&
                std[i] <= maxCellStd && chroma[i] <= maxChroma && warm[i]
        }

        val seen = BooleanArray(rows * cols)
        val out = mutableListOf<Detection>()
        for (start in candidate.indices) {
            if (!candidate[start] || seen[start]) continue
            val stack = ArrayDeque<Int>().apply { add(start) }
            seen[start] = true
            var count = 0; var minR = rows; var maxR = 0; var minC = cols; var maxC = 0; var lumaSum = 0.0
            val members = ArrayList<Int>()
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                val r = i / cols; val c = i % cols
                count++; lumaSum += mean[i]; members += i
                minR = min(minR, r); maxR = max(maxR, r); minC = min(minC, c); maxC = max(maxC, c)
                for ((dr, dc) in NEIGHBOURS) {
                    val rr = r + dr; val cc = c + dc
                    if (rr in 0 until rows && cc in 0 until cols) {
                        val j = rr * cols + cc
                        if (candidate[j] && !seen[j]) { seen[j] = true; stack.add(j) }
                    }
                }
            }
            if (count < minCells || count > maxFrameFraction * rows * cols) continue
            if (minR == 0 || minC == 0 || maxR == rows - 1 || maxC == cols - 1) continue
            if (plainBorderFraction(members, rows, cols, mean, std, wall) < minPlainBorder) continue
            val contrast = 1f - (lumaSum / count).toFloat() / wall // 0.18..0.65 for candidates
            val score = min(MAX_SCORE, 0.15f + 0.6f * contrast)
            val box = NRect(
                minC * cell / img.width.toFloat(), minR * cell / img.height.toFloat(),
                (maxC + 1) * cell / img.width.toFloat(), (maxR + 1) * cell / img.height.toFloat(),
            )
            out += Detection(box, DefectClass.POSSIBLE_DAMP, score, SOURCE)
        }
        return out
    }

    /** Fraction of the cells 4-adjacent to the patch (outside it) that look like plain wall. */
    private fun plainBorderFraction(
        members: List<Int>, rows: Int, cols: Int, mean: FloatArray, std: FloatArray, wall: Float,
    ): Float {
        val inside = members.toHashSet()
        val border = HashSet<Int>()
        for (i in members) {
            val r = i / cols; val c = i % cols
            for ((dr, dc) in NEIGHBOURS) {
                val rr = r + dr; val cc = c + dc
                if (rr in 0 until rows && cc in 0 until cols) {
                    val j = rr * cols + cc
                    if (j !in inside) border += j
                }
            }
        }
        if (border.isEmpty()) return 0f
        val plain = border.count { j -> kotlin.math.abs(mean[j] - wall) <= plainTolerance * wall && std[j] <= maxCellStd }
        return plain.toFloat() / border.size
    }

    companion object {
        const val MAX_SCORE = 0.5f
        const val SOURCE = "damp-heuristic/2"
        private val NEIGHBOURS = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    }
}
