package com.gharparakh.room3d.photo.android

import android.graphics.Bitmap
import com.gharparakh.room3d.photo.PanoDefect
import com.gharparakh.room3d.photo.PanoMerge
import com.gharparakh.room3d.photo.PanoRoom
import com.gharparakh.room3d.photo.PanoView
import com.gharparakh.vision.ArgbImage
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.ExposureFilter
import com.gharparakh.vision.SurfaceFilter
import com.gharparakh.vision.TileGrid
import com.gharparakh.vision.android.CrackClassifier
import com.gharparakh.vision.android.SurfaceSegmenter
import kotlin.math.floor

/**
 * Finds cracks, damp and flaking in a 360 photo with the same surface model, thresholds and
 * wall/floor/ceiling gate as the live camera, then places each one in the room. The photo is cut
 * into perspective views first (PanoView.cover), so the model sees frames like the camera's.
 *
 * Every result is a model score, not a diagnosis, exactly as on the camera screen.
 */
class PanoScanner(
    private val classifier: CrackClassifier,
    private val segmenter: SurfaceSegmenter?,
    private val crackThreshold: Float = 0.6f,
    private val dampThreshold: Float = 0.7f,
    private val flakingThreshold: Float = 0.7f,
) {
    /** Per-run counts, for the screen and docs/validation.md. */
    data class Stats(val views: Int, val tiles: Int, val judged: Int, val rawHits: Int, val ms: Long)

    /** [stop] is checked between views, so a scan for taps the user has since changed ends early. */
    fun scan(pano: Bitmap, room: PanoRoom, stop: () -> Boolean = { false }, onProgress: (Float) -> Unit = {}): Pair<List<PanoDefect>, Stats> {
        val t0 = System.currentTimeMillis()
        val src = IntArray(pano.width * pano.height).also { pano.getPixels(it, 0, pano.width, 0, 0, pano.width, pano.height) }
        val views = PanoView.cover()
        val grid = TileGrid(3, 0.25f)
        val found = mutableListOf<PanoDefect>()
        var tiles = 0
        var judged = 0
        for ((vi, view) in views.withIndex()) {
            if (stop()) break
            val viewFound = mutableListOf<PanoDefect>()
            var viewJudged = 0
            val img = render(src, pano.width, pano.height, view)
            val bmp = Bitmap.createBitmap(img.pixels, view.size, view.size, Bitmap.Config.ARGB_8888)
            try {
                val mask = segmenter?.segment(bmp)
                for (t in grid.tiles(view.size, view.size)) {
                    tiles++
                    if (!ExposureFilter.judgeable(img, t.box)) continue
                    val crop = Bitmap.createBitmap(bmp, t.x, t.y, t.size, t.size)
                    val s = try { classifier.scores(crop) } finally { crop.recycle() }
                    judged++
                    viewJudged++
                    val cx = (t.x + t.size / 2.0)
                    val cy = (t.y + t.size / 2.0)
                    val (u, v) = view.photoPoint(cx, cy)
                    val hit = room.cast(u, v) ?: continue
                    fun consider(cls: String, dc: DefectClass, score: Float, thr: Float) {
                        if (score < thr) return
                        if (mask != null && !SurfaceFilter.judgeable(t.box, mask, dc)) return
                        if (!PanoMerge.allowed(cls, hit.surface)) return
                        viewFound += PanoDefect(cls, score, u, v, hit)
                    }
                    consider("crack", DefectClass.CRACK, s.crack, crackThreshold)
                    if (classifier.hasDamp) consider("damp", DefectClass.POSSIBLE_DAMP, s.damp, dampThreshold)
                    if (classifier.hasFlaking) consider("flaking", DefectClass.POSSIBLE_FLAKING, s.flaking, flakingThreshold)
                }
            } finally {
                bmp.recycle()
            }
            // A view where most tiles read as cracks is a texture (tile pattern, brick), not cracks:
            // the live camera drops those frames too (TileMerger.isBusyTexture). Judged per view,
            // so one tiled wall cannot hide a real crack on another.
            val crackShare = viewFound.count { it.cls == "crack" }.toFloat() / viewJudged.coerceAtLeast(1)
            found += if (crackShare > BUSY_SHARE) viewFound.filter { it.cls != "crack" } else viewFound
            onProgress((vi + 1f) / views.size)
        }
        val merged = PanoMerge.merge(found)
        return merged to Stats(views.size, tiles, judged, found.size, System.currentTimeMillis() - t0)
    }

    /** Samples one perspective view from the equirectangular pixels (bilinear). */
    private fun render(src: IntArray, w: Int, h: Int, view: PanoView): ArgbImage {
        val n = view.size
        val out = IntArray(n * n)
        for (py in 0 until n) for (px in 0 until n) {
            val (u, v) = view.photoPoint(px + 0.5, py + 0.5)
            out[py * n + px] = bilinear(src, w, h, u * w - 0.5f, v * h - 0.5f)
        }
        return ArgbImage(n, n, out)
    }

    private fun bilinear(src: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        fun at(xx: Int, yy: Int): Int = src[yy.coerceIn(0, h - 1) * w + Math.floorMod(xx, w)]
        val a = at(x0, y0); val b = at(x0 + 1, y0); val c = at(x0, y0 + 1); val d = at(x0 + 1, y0 + 1)
        fun ch(p: Int, s: Int) = (p shr s) and 0xff
        fun mix(s: Int): Int {
            val top = ch(a, s) * (1 - fx) + ch(b, s) * fx
            val bot = ch(c, s) * (1 - fx) + ch(d, s) * fx
            return (top * (1 - fy) + bot * fy).toInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    companion object {
        /** Share of a view's judged tiles above the crack threshold beyond which its crack hits are treated as texture. UNVERIFIED. */
        const val BUSY_SHARE = 0.3f
    }
}
