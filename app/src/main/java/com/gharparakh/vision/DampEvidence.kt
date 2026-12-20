package com.gharparakh.vision

/**
 * Evidence rule for model "possible damp" boxes. On the Galaxy F34 the surface model marked plain,
 * evenly lit white walls as damp at 84 to 100 % (docs/validation.md, 2026-12-17). Seepage, mould
 * and tide marks are darker than the clean wall around them; a box that is not visibly darker than
 * the rest of the frame has no evidence beyond the model score, so it is dropped.
 *
 * Limit: pale efflorescence (white salt bloom) is not darker and is dropped too. The rule trades
 * those misses for far fewer false alarms on plain walls; the UI tells the user to check by eye.
 */
object DampEvidence {
    /** A damp box must be at most this fraction of the surrounding wall's median brightness. */
    const val MAX_RELATIVE_LUMA = 0.90f

    /** Too little wall outside the box to compare with: the box is kept only if the model was very sure. */
    const val MIN_OUTSIDE_SAMPLES = 50

    fun keep(box: NRect, img: ArgbImage, stride: Int = 2): Boolean {
        val inside = ArrayList<Float>()
        val outside = ArrayList<Float>()
        val x0 = (box.left * img.width).toInt()
        val x1 = (box.right * img.width).toInt()
        val y0 = (box.top * img.height).toInt()
        val y1 = (box.bottom * img.height).toInt()
        var y = 0
        while (y < img.height) {
            var x = 0
            while (x < img.width) {
                val l = img.luma(x, y)
                if (x in x0 until x1 && y in y0 until y1) inside += l else outside += l
                x += stride
            }
            y += stride
        }
        if (inside.isEmpty() || outside.size < MIN_OUTSIDE_SAMPLES) return false
        val wall = median(outside)
        if (wall <= 1f) return false
        return median(inside) <= wall * MAX_RELATIVE_LUMA
    }

    /** Keeps every non-damp detection, and damp detections that pass [keep]. */
    fun filter(detections: List<Detection>, img: ArgbImage): List<Detection> =
        detections.filter { it.cls != DefectClass.POSSIBLE_DAMP || keep(it.box, img) }

    private fun median(v: ArrayList<Float>): Float {
        v.sort()
        return v[v.size / 2]
    }
}
