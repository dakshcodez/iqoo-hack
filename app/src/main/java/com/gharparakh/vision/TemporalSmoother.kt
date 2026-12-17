package com.gharparakh.vision

/**
 * Stops the overlay flickering (ARCHITECTURE.md 5.3): a detection is shown only after it has been
 * matched (same class, IoU >= [minIou]) in [confirmFrames] consecutive frames, and stays for
 * [holdFrames] frames after it was last seen. Shown boxes and scores are smoothed with an
 * exponential moving average.
 */
class TemporalSmoother(
    val confirmFrames: Int = 3,
    val holdFrames: Int = 2,
    val minIou: Float = 0.3f,
    val alpha: Float = 0.5f,
) {
    private class Track(var det: Detection, var hits: Int, var missed: Int)

    private val tracks = mutableListOf<Track>()

    fun update(frame: List<Detection>): List<Detection> {
        val unmatched = frame.toMutableList()
        for (t in tracks) {
            val best = unmatched
                .filter { it.cls == t.det.cls }
                .maxByOrNull { it.box.iou(t.det.box) }
                ?.takeIf { it.box.iou(t.det.box) >= minIou }
            if (best != null) {
                unmatched.remove(best)
                t.det = blend(t.det, best)
                t.hits++
                t.missed = 0
            } else {
                t.missed++
                if (t.hits < confirmFrames) t.hits = 0 // unconfirmed tracks must be consecutive
            }
        }
        tracks.removeAll { it.missed > holdFrames || (it.hits == 0) }
        unmatched.forEach { tracks += Track(it, 1, 0) }
        return tracks.filter { it.hits >= confirmFrames }.map { it.det }
    }

    fun reset() = tracks.clear()

    private fun blend(old: Detection, new: Detection): Detection {
        fun mix(a: Float, b: Float) = a + alpha * (b - a)
        return new.copy(
            box = NRect(mix(old.box.left, new.box.left), mix(old.box.top, new.box.top),
                mix(old.box.right, new.box.right), mix(old.box.bottom, new.box.bottom)),
            score = mix(old.score, new.score),
        )
    }
}
