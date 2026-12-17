package com.gharparakh.vision

/**
 * What the camera is looking at, so findings can say where they are ("crack on wall") and the
 * screen can show checks for the items in view. Two models feed it (see android/SceneModels.kt):
 * - a 32-class ADE20K segmenter: wall, floor, ceiling, door, window, cabinet ... per pixel;
 * - a COCO object detector: sink, toilet, refrigerator, oven, tv, furniture ...
 *
 * Neither model knows Indian flats specifically. Both are screening aids, and an item that is
 * not recognised can still be inspected by hand.
 */
enum class SceneItem(val structural: Boolean = false) {
    WALL(true), FLOOR(true), CEILING(true),
    DOOR, WINDOW, CABINET, MIRROR, CURTAIN, SHELF,
    SINK, TOILET, BATHTUB, REFRIGERATOR, OVEN, MICROWAVE, TV, FURNITURE, PLANT,
}

object SceneLabels {
    /**
     * Index -> item for the ADE20K 32-class model: 0 is "other", 1..31 are the first 31 ADE20K
     * classes. Checked on CC0 Poly Haven room panoramas: 1 covers walls, 4 floors, 6 ceilings,
     * 15 doors and 24 sofas. The rest follows the ADE20K order and is UNVERIFIED.
     */
    val ADE: Map<Int, SceneItem> = mapOf(
        1 to SceneItem.WALL, 2 to SceneItem.WALL /* building */, 4 to SceneItem.FLOOR,
        6 to SceneItem.CEILING, 8 to SceneItem.FURNITURE /* bed */, 9 to SceneItem.WINDOW,
        11 to SceneItem.CABINET, 15 to SceneItem.DOOR, 16 to SceneItem.FURNITURE /* table */,
        18 to SceneItem.PLANT, 19 to SceneItem.CURTAIN, 20 to SceneItem.FURNITURE /* chair */,
        24 to SceneItem.FURNITURE /* sofa */, 25 to SceneItem.SHELF, 28 to SceneItem.MIRROR,
        29 to SceneItem.FLOOR /* rug lies on the floor */, 31 to SceneItem.FURNITURE /* armchair */,
    )

    /** COCO label (as in the detector's label map) -> item. Labels not listed are ignored. */
    val COCO: Map<String, SceneItem> = mapOf(
        "sink" to SceneItem.SINK, "toilet" to SceneItem.TOILET, "refrigerator" to SceneItem.REFRIGERATOR,
        "oven" to SceneItem.OVEN, "microwave" to SceneItem.MICROWAVE, "toaster" to SceneItem.MICROWAVE,
        "tv" to SceneItem.TV, "chair" to SceneItem.FURNITURE, "couch" to SceneItem.FURNITURE,
        "bed" to SceneItem.FURNITURE, "dining table" to SceneItem.FURNITURE, "potted plant" to SceneItem.PLANT,
    )
}

/** Per-pixel ADE20K class indices for the analysed frame, row-major, any resolution. */
class SurfaceMask(val width: Int, val height: Int, val classes: ByteArray) {
    init {
        require(classes.size == width * height)
    }

    private fun itemAt(x: Int, y: Int): SceneItem? = SceneLabels.ADE[classes[y * width + x].toInt() and 0xff]

    /** Fraction of pixels in [box] that are walls, floors or ceilings. */
    fun structuralFraction(box: NRect): Float {
        var n = 0
        var hit = 0
        forEachPixel(box) { item -> n++; if (item?.structural == true) hit++ }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    /** Fraction of pixels in [box] that are glass or fabric: windows, mirrors, curtains. */
    fun glassFraction(box: NRect): Float {
        var n = 0
        var hit = 0
        forEachPixel(box) { item -> n++; if (item in GLASS) hit++ }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    /** The most common structural item in [box], or null if there is none. */
    fun dominantStructure(box: NRect): SceneItem? {
        val counts = IntArray(SceneItem.entries.size)
        forEachPixel(box) { item -> if (item?.structural == true) counts[item.ordinal]++ }
        val best = counts.indices.maxBy { counts[it] }
        return if (counts[best] == 0) null else SceneItem.entries[best]
    }

    /** Items covering at least [minFraction] of the frame, largest first. */
    fun items(minFraction: Float = 0.03f): List<SceneItem> {
        val counts = IntArray(SceneItem.entries.size)
        for (b in classes) SceneLabels.ADE[b.toInt() and 0xff]?.let { counts[it.ordinal]++ }
        return counts.indices.filter { counts[it] >= minFraction * classes.size }
            .sortedByDescending { counts[it] }.map { SceneItem.entries[it] }
    }

    private inline fun forEachPixel(box: NRect, f: (SceneItem?) -> Unit) {
        val x0 = (box.left * width).toInt().coerceIn(0, width - 1)
        val x1 = (box.right * width).toInt().coerceIn(x0 + 1, width)
        val y0 = (box.top * height).toInt().coerceIn(0, height - 1)
        val y1 = (box.bottom * height).toInt().coerceIn(y0 + 1, height)
        for (y in y0 until y1) for (x in x0 until x1) f(itemAt(x, y))
    }
}

private val GLASS = setOf(SceneItem.WINDOW, SceneItem.MIRROR, SceneItem.CURTAIN)

/** One detected object, box in normalised frame coordinates. */
data class SceneObject(val item: SceneItem, val label: String, val score: Float, val box: NRect)

/** Everything known about the scene for one frame. */
data class SceneSummary(val items: List<SceneItem>, val objects: List<SceneObject>) {
    companion object {
        val EMPTY = SceneSummary(emptyList(), emptyList())

        fun of(mask: SurfaceMask?, objects: List<SceneObject>): SceneSummary {
            val fromMask = mask?.items().orEmpty()
            val fromObjects = objects.sortedByDescending { it.score }.map { it.item }
            return SceneSummary((fromObjects + fromMask).distinct(), objects)
        }
    }
}

object SurfaceFilter {
    /**
     * Tiles whose pixels are less than this fraction wall, floor or ceiling get no crack or damp
     * score: furniture, shelves, appliances and windows are not what a flat inspection judges, and
     * were the main source of false boxes. UNVERIFIED value, chosen on CC0 room images.
     */
    const val MIN_STRUCTURAL = 0.4f

    /**
     * Tiles that are at least this much window, mirror or curtain get no score either: a hazy
     * window next to a wall was marked "possible damp" on the emulator. UNVERIFIED value.
     */
    const val MAX_GLASS = 0.3f

    /** Zeroes [scores] for tiles that are not mostly structure. No mask: scores pass unchanged. */
    fun gate(tiles: List<Tile>, scores: FloatArray, mask: SurfaceMask?): FloatArray {
        if (mask == null) return scores
        return FloatArray(scores.size) { i ->
            val box = tiles[i].box
            if (mask.structuralFraction(box) >= MIN_STRUCTURAL && mask.glassFraction(box) < MAX_GLASS) scores[i] else 0f
        }
    }

    /** Adds the surface each detection sits on, when the mask knows it. */
    fun label(dets: List<Detection>, mask: SurfaceMask?): List<Detection> =
        if (mask == null) dets else dets.map { it.copy(surface = mask.dominantStructure(it.box)) }
}

object ExposureFilter {
    /** Luma at or above this is treated as clipped (blown out). */
    const val CLIPPED_LUMA = 240f

    /**
     * Tiles with more than this fraction of clipped pixels get no defect score: a blown-out
     * window or lamp has no texture left to judge, and pale glare looked like a stain to the model
     * (seen on the emulator's test room).
     */
    const val MAX_CLIPPED = 0.25f

    fun clippedFraction(img: ArgbImage, box: NRect): Float {
        val x0 = (box.left * img.width).toInt().coerceIn(0, img.width - 1)
        val x1 = (box.right * img.width).toInt().coerceIn(x0 + 1, img.width)
        val y0 = (box.top * img.height).toInt().coerceIn(0, img.height - 1)
        val y1 = (box.bottom * img.height).toInt().coerceIn(y0 + 1, img.height)
        var n = 0
        var hit = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            n++
            if (img.luma(x, y) >= CLIPPED_LUMA) hit++
        }
        return hit.toFloat() / n
    }

    /** Zeroes [scores] for over-exposed tiles; [img] is the analysed frame at any scale. */
    fun gate(tiles: List<Tile>, scores: FloatArray, img: ArgbImage): FloatArray =
        FloatArray(scores.size) { i -> if (clippedFraction(img, tiles[i].box) > MAX_CLIPPED) 0f else scores[i] }
}
