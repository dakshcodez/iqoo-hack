package com.gharparakh.vision

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Maps boxes from the analysed frame onto the preview. The preview is drawn centre-cropped
 * (`ContentScale.Crop`, the same as PreviewView's FILL_CENTER): the frame is scaled to cover the
 * view and centred, so parts of it fall outside the view on one axis. Pure, so the mapping is
 * tested on the JVM.
 */
object OverlayMapping {
    /** [box] (normalised in a [frameW] x [frameH] upright frame) in view pixels. */
    fun toView(box: NRect, frameW: Int, frameH: Int, viewW: Float, viewH: Float): NRect {
        val scale = max(viewW / frameW, viewH / frameH)
        val dx = (viewW - frameW * scale) / 2
        val dy = (viewH - frameH * scale) / 2
        return NRect(
            dx + box.left * frameW * scale, dy + box.top * frameH * scale,
            dx + box.right * frameW * scale, dy + box.bottom * frameH * scale,
        )
    }

    /** [r] clipped to the view, or null if none of it is visible (it lies in the cropped margin). */
    fun clipToView(r: NRect, viewW: Float, viewH: Float): NRect? {
        val c = NRect(r.left.coerceIn(0f, viewW), r.top.coerceIn(0f, viewH), r.right.coerceIn(0f, viewW), r.bottom.coerceIn(0f, viewH))
        return if (c.width <= 1f || c.height <= 1f) null else c
    }

    /** The score as a whole percentage, the same on screen and in the saved overlay. */
    fun percent(score: Float): Int = (score.coerceIn(0f, 1f) * 100).roundToInt()
}
