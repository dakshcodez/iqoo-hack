package com.gharparakh.vision

import kotlin.math.max
import kotlin.math.min

/** Axis-aligned box in normalised image coordinates (0..1, origin top-left). */
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = max(0f, width) * max(0f, height)

    fun union(o: NRect) = NRect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    fun intersection(o: NRect): Float {
        val w = min(right, o.right) - max(left, o.left)
        val h = min(bottom, o.bottom) - max(top, o.top)
        return if (w <= 0f || h <= 0f) 0f else w * h
    }

    fun iou(o: NRect): Float {
        val i = intersection(o)
        val u = area + o.area - i
        return if (u <= 0f) 0f else i / u
    }

    /** True if the boxes overlap or touch (within [slack]). */
    fun touches(o: NRect, slack: Float = 1e-4f) =
        left <= o.right + slack && o.left <= right + slack && top <= o.bottom + slack && o.top <= bottom + slack
}

enum class DefectClass(val findingType: String) {
    CRACK("crack"),
    /** Never a diagnosis: the UI always says "possible damp" (CLAUDE.md honest limits). */
    POSSIBLE_DAMP("damp_patch"),
    /**
     * Peeling paint or broken (spalled) plaster, from the 4-class surface model. Saved as a finish
     * defect. Like damp it is "possible": flaking paint usually has a cause (seepage, poor surface
     * preparation) that the camera cannot see.
     */
    POSSIBLE_FLAKING("finish_defect"),
}

/** One thing drawn on the overlay. */
data class Detection(
    val box: NRect,
    val cls: DefectClass,
    /** Model or heuristic score in 0..1. Shown to the user as confidence. */
    val score: Float,
    /** e.g. "crack-mnv3s/20261217" or "damp-heuristic/1". */
    val source: String,
    /** Wall, floor or ceiling under the box, from the surface segmenter. Null when unknown. */
    val surface: SceneItem? = null,
)
