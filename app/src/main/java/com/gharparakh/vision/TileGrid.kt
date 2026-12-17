package com.gharparakh.vision

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** A square tile cut from the frame, in pixels and normalised coordinates. */
data class Tile(val x: Int, val y: Int, val size: Int, val box: NRect, val row: Int, val col: Int)

/**
 * The crack model classifies square patches, so a frame is covered by overlapping square tiles.
 * [tilesAcross] tiles fit across the shorter side; [overlap] is the fraction each tile overlaps
 * its neighbour. Tiles are spread evenly so the first and last touch the frame edges.
 */
class TileGrid(val tilesAcross: Int = 3, val overlap: Float = 0.25f) {
    init {
        require(tilesAcross >= 1)
        require(overlap in 0f..0.9f)
    }

    fun tiles(width: Int, height: Int): List<Tile> {
        val short = minOf(width, height)
        // n tiles of size s with overlap o cover s * (n - (n - 1) * o) pixels.
        val size = (short / (tilesAcross - (tilesAcross - 1) * overlap)).roundToInt().coerceAtMost(short)
        val cols = count(width, size)
        val rows = count(height, size)
        val out = ArrayList<Tile>(rows * cols)
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = position(c, cols, width, size)
            val y = position(r, rows, height, size)
            out += Tile(x, y, size, NRect(x / width.toFloat(), y / height.toFloat(),
                (x + size) / width.toFloat(), (y + size) / height.toFloat()), r, c)
        }
        return out
    }

    private fun count(length: Int, size: Int): Int {
        if (length <= size) return 1
        val step = size * (1 - overlap)
        return max(1, ceil((length - size) / step).toInt() + 1)
    }

    private fun position(i: Int, n: Int, length: Int, size: Int): Int =
        if (n == 1) (length - size) / 2 else ((length - size).toLong() * i / (n - 1)).toInt()
}

/**
 * Turns per-tile crack probabilities into overlay boxes: tiles at or above [threshold] are kept,
 * and touching positive tiles are merged into one box whose score is the highest tile score.
 */
object TileMerger {
    /**
     * A crack is thin and crosses few tiles. When more than this fraction of tiles score positive,
     * the frame is a busy texture (wood grain, tile pattern, shelves) the model was not trained
     * on, and its output there is not meaningful. Seen on the emulator's test room.
     */
    const val MAX_POSITIVE_FRACTION = 0.5f

    /**
     * Damp must stand out from the wall around it, as in [DampHeuristic]. When more than this
     * fraction of the tiles judged for damp score positive, the model is reading the colour of the
     * whole wall or the light, not a patch: on the Galaxy F34 every plain white wall indoors scored
     * 90 to 100% "possible damp" across the whole view. UNVERIFIED value.
     */
    const val MAX_DAMP_FRACTION = 0.5f

    /** True when more than [MAX_DAMP_FRACTION] of the [judged] tiles score damp at or above [threshold]. */
    fun isWholeViewDamp(scores: FloatArray, threshold: Float, judged: Int): Boolean =
        judged > 0 && scores.count { it >= threshold } > MAX_DAMP_FRACTION * judged

    /** True when so many tiles are positive that the frame should be treated as texture, not cracks. */
    fun isBusyTexture(scores: FloatArray, threshold: Float): Boolean =
        scores.isNotEmpty() && scores.count { it >= threshold } > MAX_POSITIVE_FRACTION * scores.size

    /**
     * [dropBusy] applies the busy-texture rule. It suits cracks, which are thin; a damp patch can
     * honestly cover most of the frame, so damp merges pass false.
     */
    fun merge(tiles: List<Tile>, scores: FloatArray, threshold: Float, cls: DefectClass, source: String,
              dropBusy: Boolean = true): List<Detection> {
        require(tiles.size == scores.size)
        if (dropBusy && isBusyTexture(scores, threshold)) return emptyList()
        val boxes = tiles.indices.filter { scores[it] >= threshold }.map { it to tiles[it].box }.toMutableList()
        val groups = mutableListOf<Pair<NRect, Float>>()
        while (boxes.isNotEmpty()) {
            val (first, firstBox) = boxes.removeAt(0)
            var box = firstBox
            var score = scores[first]
            var grew = true
            while (grew) {
                grew = false
                val it = boxes.iterator()
                while (it.hasNext()) {
                    val (i, b) = it.next()
                    if (b.touches(box)) {
                        box = box.union(b)
                        score = maxOf(score, scores[i])
                        it.remove()
                        grew = true
                    }
                }
            }
            groups += box to score
        }
        return groups.map { (b, s) -> Detection(b, cls, s, source) }
    }
}
