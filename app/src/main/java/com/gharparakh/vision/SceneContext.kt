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
    SINK, TOILET, BATHTUB, REFRIGERATOR, OVEN, MICROWAVE, TV, PLANT,
    CHAIR, TABLE, BED, SOFA, BAG,
}

object SceneLabels {
    /**
     * Index -> item for the ADE20K 32-class model: 0 is "other", 1..31 are the first 31 ADE20K
     * classes. Checked on CC0 Poly Haven room panoramas: 1 covers walls, 4 floors, 6 ceilings,
     * 15 doors and 24 sofas. The rest follows the ADE20K order and is UNVERIFIED.
     *
     * "building" (2) is not a wall here: indoors it is the block across the road seen through a
     * window, and counting it as wall let window tiles through the surface gate. "rug" (29) is not
     * the floor either: it is fabric lying on it, and a floor check cannot judge it.
     */
    val ADE: Map<Int, SceneItem> = mapOf(
        1 to SceneItem.WALL, 4 to SceneItem.FLOOR,
        6 to SceneItem.CEILING, 8 to SceneItem.BED, 9 to SceneItem.WINDOW,
        11 to SceneItem.CABINET /* cabinet; Indian steel and wooden wardrobes land here */, 15 to SceneItem.DOOR,
        16 to SceneItem.TABLE, 18 to SceneItem.PLANT, 19 to SceneItem.CURTAIN, 20 to SceneItem.CHAIR,
        24 to SceneItem.SOFA, 25 to SceneItem.SHELF, 28 to SceneItem.MIRROR,
        31 to SceneItem.CHAIR /* armchair */,
    )

    /**
     * ADE20K classes that only appear indoors through a window or an open balcony door: building,
     * sky, tree, road, grass, sidewalk, earth, mountain, car, water, house, sea, field. Plus
     * person (13), painting (23) and rug (29), which are in a room but are not its surfaces.
     */
    val ADE_NOT_SURFACE_EXTRA: Set<Int> = setOf(2, 3, 5, 7, 10, 12, 13, 14, 17, 21, 22, 23, 26, 27, 29, 30)

    /**
     * True for ADE20K indices that are named and are not a wall, floor or ceiling: windows, doors,
     * furniture, glass, fabric and the outdoor classes. Unlabelled pixels (0) are not counted,
     * because skirting, switchboards and grout often land there.
     */
    val NOT_SURFACE: BooleanArray = BooleanArray(256) { i ->
        (ADE[i]?.let { !it.structural } ?: false) || i in ADE_NOT_SURFACE_EXTRA
    }

    /** COCO label (as in the detector's label map) -> item. Labels not listed are ignored. */
    val COCO: Map<String, SceneItem> = mapOf(
        "sink" to SceneItem.SINK, "toilet" to SceneItem.TOILET, "refrigerator" to SceneItem.REFRIGERATOR,
        "oven" to SceneItem.OVEN, "microwave" to SceneItem.MICROWAVE, "toaster" to SceneItem.MICROWAVE,
        "tv" to SceneItem.TV, "chair" to SceneItem.CHAIR, "couch" to SceneItem.SOFA,
        "bed" to SceneItem.BED, "dining table" to SceneItem.TABLE, "potted plant" to SceneItem.PLANT,
        "backpack" to SceneItem.BAG, "handbag" to SceneItem.BAG, "suitcase" to SceneItem.BAG,
    )

    /**
     * Detector boxes below this score are dropped. The detector's own default (0.45) named a plain
     * wall on the iQOO Z10 as furniture. 0.55 is UNVERIFIED beyond that check.
     */
    const val MIN_OBJECT_SCORE = 0.55f

    /**
     * A detector box covering more than this fraction of the frame, on pixels the segmenter calls
     * mostly wall, floor or ceiling ([MAX_STRUCTURAL_UNDER_BIG_BOX]), is a false "object" read
     * from the room itself, unless the detector is very sure ([SURE_OBJECT_SCORE]).
     */
    const val BIG_BOX_AREA = 0.5f
    const val MAX_STRUCTURAL_UNDER_BIG_BOX = 0.6f
    const val SURE_OBJECT_SCORE = 0.8f

    /**
     * A non-structural segmenter class must cover this much of the frame to be listed "in view"; a
     * few per cent of "bed" or "table" pixels on a plain wall is the segmenter's noise. Walls,
     * floors and ceilings keep the 3 % bar. UNVERIFIED values.
     */
    const val MIN_ITEM_FRACTION = 0.06f
    const val MIN_STRUCTURE_FRACTION = 0.03f

    /** True when the segmenter overrules [obj]: see [BIG_BOX_AREA]. */
    fun overruled(obj: SceneObject, mask: SurfaceMask?): Boolean {
        if (obj.score < MIN_OBJECT_SCORE) return true
        if (mask == null || obj.score >= SURE_OBJECT_SCORE) return false
        val b = obj.box
        val area = (b.right - b.left).coerceAtLeast(0f) * (b.bottom - b.top).coerceAtLeast(0f)
        return area > BIG_BOX_AREA && mask.structuralFraction(b) >= MAX_STRUCTURAL_UNDER_BIG_BOX
    }
}

/** Per-pixel ADE20K class indices for the analysed frame, row-major, any resolution. */
class SurfaceMask(val width: Int, val height: Int, val classes: ByteArray) {
    init {
        require(classes.size == width * height)
    }

    /** Fraction of pixels in [box] that are walls, floors or ceilings. */
    fun structuralFraction(box: NRect): Float {
        var n = 0
        var hit = 0
        forEachPixel(box) { item -> n++; if (item?.structural == true) hit++ }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    /** Fraction of pixels in [box] that are one of [items]. */
    fun fractionOf(box: NRect, items: Set<SceneItem>): Float {
        var n = 0
        var hit = 0
        forEachPixel(box) { item -> n++; if (item in items) hit++ }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    /** Fraction of pixels in [box] that are glass or fabric: windows, mirrors, curtains. */
    fun glassFraction(box: NRect): Float = fractionOf(box, GLASS)

    /**
     * Fraction of pixels in [box] that the segmenter named as something other than a wall, floor
     * or ceiling ([SceneLabels.NOT_SURFACE]): windows, doors, furniture, sky, buildings outside.
     */
    fun notSurfaceFraction(box: NRect): Float {
        var n = 0
        var hit = 0
        forEachIndex(box) { idx -> n++; if (SceneLabels.NOT_SURFACE[idx]) hit++ }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    /** The most common structural item in [box], or null if there is none. */
    fun dominantStructure(box: NRect): SceneItem? {
        val counts = IntArray(SceneItem.entries.size)
        forEachPixel(box) { item -> if (item?.structural == true) counts[item.ordinal]++ }
        val best = counts.indices.maxBy { counts[it] }
        return if (counts[best] == 0) null else SceneItem.entries[best]
    }

    /**
     * Items covering at least [SceneLabels.MIN_STRUCTURE_FRACTION] (walls, floors, ceilings) or
     * [SceneLabels.MIN_ITEM_FRACTION] (everything else) of the frame, largest first.
     */
    fun items(): List<SceneItem> = fractions().filter { (item, f) ->
        f >= if (item.structural) SceneLabels.MIN_STRUCTURE_FRACTION else SceneLabels.MIN_ITEM_FRACTION
    }.map { it.first }

    /** Every item the segmenter found with its fraction of the frame, largest first. */
    fun fractions(): List<Pair<SceneItem, Float>> {
        val counts = IntArray(SceneItem.entries.size)
        for (b in classes) SceneLabels.ADE[b.toInt() and 0xff]?.let { counts[it.ordinal]++ }
        return counts.indices.filter { counts[it] > 0 }.sortedByDescending { counts[it] }
            .map { SceneItem.entries[it] to counts[it].toFloat() / classes.size }
    }

    private inline fun forEachPixel(box: NRect, f: (SceneItem?) -> Unit) =
        forEachIndex(box) { idx -> f(SceneLabels.ADE[idx]) }

    private inline fun forEachIndex(box: NRect, f: (Int) -> Unit) {
        val x0 = (box.left * width).toInt().coerceIn(0, width - 1)
        val x1 = (box.right * width).toInt().coerceIn(x0 + 1, width)
        val y0 = (box.top * height).toInt().coerceIn(0, height - 1)
        val y1 = (box.bottom * height).toInt().coerceIn(y0 + 1, height)
        for (y in y0 until y1) for (x in x0 until x1) f(classes[y * width + x].toInt() and 0xff)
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
            val kept = objects.filterNot { SceneLabels.overruled(it, mask) }
            val fromMask = mask?.items().orEmpty()
            val fromObjects = kept.sortedByDescending { it.score }.map { it.item }
            return SceneSummary((fromObjects + fromMask).distinct(), kept)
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
     * Tiles that are at least this much a named non-surface ([SceneLabels.NOT_SURFACE]: window,
     * door, furniture, sky, a building outside ...) get no score either. This used to count only
     * window, mirror and curtain, so a tile 40% wall and 60% sofa or wooden door still passed.
     * UNVERIFIED value.
     */
    const val MAX_NOT_SURFACE = 0.3f

    /**
     * The surfaces each class is judged on. Cracks: walls, floors and ceilings. Damp: walls and
     * ceilings only. The model's damp examples are mould and water-stain photos on walls plus
     * stains drawn on textures, so on a floor it mistakes wood grain and tile colour for stains
     * (a wooden floor was marked "possible damp"), and floor damp is better found by TapSound and
     * by touch.
     */
    fun surfacesFor(cls: DefectClass): Set<SceneItem> = when (cls) {
        DefectClass.CRACK -> STRUCTURE
        DefectClass.POSSIBLE_DAMP -> WALL_OR_CEILING
        // Peeling paint and spalled plaster were only trained on wall and ceiling photos (BD3).
        DefectClass.POSSIBLE_FLAKING -> WALL_OR_CEILING
    }

    /** True when [box] is mostly a surface [cls] is judged on and not much of anything else. */
    fun judgeable(box: NRect, mask: SurfaceMask, cls: DefectClass): Boolean =
        mask.fractionOf(box, surfacesFor(cls)) >= MIN_STRUCTURAL && mask.notSurfaceFraction(box) < MAX_NOT_SURFACE

    /**
     * Zeroes [scores] for tiles that are not mostly a surface [cls] is judged on. No mask: scores
     * pass unchanged (the caller decides, with [SceneGate], whether that is allowed).
     */
    fun gate(tiles: List<Tile>, scores: FloatArray, mask: SurfaceMask?, cls: DefectClass = DefectClass.CRACK): FloatArray {
        if (mask == null) return scores
        return FloatArray(scores.size) { i -> if (judgeable(tiles[i].box, mask, cls)) scores[i] else 0f }
    }

    /** Drops detections (from the damp heuristic, which has no tiles) whose box fails [judgeable]. */
    fun keep(dets: List<Detection>, mask: SurfaceMask?): List<Detection> =
        if (mask == null) dets else dets.filter { judgeable(it.box, mask, it.cls) }

    /** Adds the surface each detection sits on, when the mask knows it. */
    fun label(dets: List<Detection>, mask: SurfaceMask?): List<Detection> =
        if (mask == null) dets else dets.map { it.copy(surface = mask.dominantStructure(it.box)) }
}

private val STRUCTURE = setOf(SceneItem.WALL, SceneItem.FLOOR, SceneItem.CEILING)
private val WALL_OR_CEILING = setOf(SceneItem.WALL, SceneItem.CEILING)

/**
 * Whether the surface mask can be used for this frame. The segmenter runs about once a second on
 * its own thread, so the first frames after the screen opens have no mask, and a mask from long
 * ago describes where the camera used to point.
 */
object SceneGate {
    enum class Mode {
        /** A fresh mask exists: gate tiles with it. */
        GATED,
        /** The segmenter is loaded but has no fresh mask yet: judge nothing rather than everything. */
        WAITING,
        /** No segmenter (missing or switched off): tiles pass ungated and the screen says so. */
        OFF,
    }

    /**
     * A mask older than this many scene intervals is stale. The camera moves while the user walks,
     * so an old mask would put wall labels on a window. UNVERIFIED: tune with phone latency.
     */
    const val MAX_AGE_INTERVALS = 3

    /** Never call a mask stale sooner than this, so a slow phone's segmenter is not always stale. */
    const val MIN_MAX_AGE_MS = 2500L

    fun mode(segmenterOn: Boolean, maskAgeMs: Long?, sceneIntervalMs: Long): Mode = when {
        !segmenterOn -> Mode.OFF
        maskAgeMs == null || maskAgeMs > maxAgeMs(sceneIntervalMs) -> Mode.WAITING
        else -> Mode.GATED
    }

    fun maxAgeMs(sceneIntervalMs: Long): Long = maxOf(MIN_MAX_AGE_MS, MAX_AGE_INTERVALS * sceneIntervalMs)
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

    /**
     * Tiles darker than this mean luma get no score: under a bed, behind a door or in a dark
     * corner the camera's noise and shadow look like mould. The screen already suggests the torch.
     * UNVERIFIED value.
     */
    const val MIN_MEAN_LUMA = 40f

    /** Tiles brighter than this mean luma are glare or sky even when few pixels clip. UNVERIFIED. */
    const val MAX_MEAN_LUMA = 225f

    fun clippedFraction(img: ArgbImage, box: NRect): Float = stats(img, box).clipped

    fun meanLuma(img: ArgbImage, box: NRect): Float = stats(img, box).mean

    /** True when [box] is neither blown out nor too dark or bright to judge. */
    fun judgeable(img: ArgbImage, box: NRect): Boolean {
        val s = stats(img, box)
        return s.clipped <= MAX_CLIPPED && s.mean >= MIN_MEAN_LUMA && s.mean <= MAX_MEAN_LUMA
    }

    /** Zeroes [scores] for tiles that fail [judgeable]; [img] is the analysed frame at any scale. */
    fun gate(tiles: List<Tile>, scores: FloatArray, img: ArgbImage): FloatArray =
        FloatArray(scores.size) { i -> if (judgeable(img, tiles[i].box)) scores[i] else 0f }

    private class Stats(val mean: Float, val clipped: Float)

    private fun stats(img: ArgbImage, box: NRect): Stats {
        val x0 = (box.left * img.width).toInt().coerceIn(0, img.width - 1)
        val x1 = (box.right * img.width).toInt().coerceIn(x0 + 1, img.width)
        val y0 = (box.top * img.height).toInt().coerceIn(0, img.height - 1)
        val y1 = (box.bottom * img.height).toInt().coerceIn(y0 + 1, img.height)
        var n = 0
        var hit = 0
        var sum = 0.0
        for (y in y0 until y1) for (x in x0 until x1) {
            val l = img.luma(x, y)
            n++
            sum += l
            if (l >= CLIPPED_LUMA) hit++
        }
        return Stats((sum / n).toFloat(), hit.toFloat() / n)
    }
}

/**
 * Uses which way the camera points to settle wall, floor and ceiling. A close, plain floor tile and
 * a plain wall look the same to the segmenter (on the iQOO Z10 a floor was listed as wall), but
 * the phone knows its own tilt: pointed steeply down it sees floor, steeply up it sees ceiling.
 * Only the three structural classes are relabelled; furniture, doors and windows keep their class.
 */
object TiltPrior {
    /** Camera axis more than this many degrees below (or above) the horizon. UNVERIFIED value. */
    const val STEEP_DEG = 55f

    private const val WALL: Byte = 1
    private const val FLOOR: Byte = 4
    private const val CEILING: Byte = 6

    /** [downDeg]: camera axis angle below the horizon, -90 (straight up) to 90 (straight down). */
    fun apply(mask: SurfaceMask, downDeg: Float?): SurfaceMask {
        if (downDeg == null) return mask
        val (from, to) = when {
            downDeg >= STEEP_DEG -> setOf(WALL, CEILING) to FLOOR
            downDeg <= -STEEP_DEG -> setOf(WALL, FLOOR) to CEILING
            else -> return mask
        }
        val out = mask.classes.copyOf()
        for (i in out.indices) if (out[i] in from) out[i] = to
        return SurfaceMask(mask.width, mask.height, out)
    }

    /**
     * Camera axis angle below the horizon from a gravity reading in device coordinates (x right,
     * y up the screen, z out of the screen). The back camera looks along -z, so lying flat with
     * the screen up (gravity on +z) it points straight down: 90.
     */
    fun downDegrees(gx: Float, gy: Float, gz: Float): Float? {
        val g = kotlin.math.sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1f) return null
        return Math.toDegrees(kotlin.math.asin((gz / g).coerceIn(-1f, 1f).toDouble())).toFloat()
    }
}

/** Room types the inspection's room codes name (NewInspectionScreen, QR room tags). */
enum class RoomKind {
    LIVING, KITCHEN, BEDROOM, BATHROOM, BALCONY;

    companion object {
        fun fromCode(code: String?): RoomKind? {
            val c = code?.uppercase() ?: return null
            return when {
                c.startsWith("BAL") -> BALCONY
                c.startsWith("BA") || c.startsWith("WC") || c.startsWith("TOI") -> BATHROOM
                c.startsWith("KIT") -> KITCHEN
                c.startsWith("BR") || c.startsWith("BED") -> BEDROOM
                c.startsWith("LIV") || c.startsWith("HALL") || c.startsWith("DIN") -> LIVING
                else -> null
            }
        }
    }
}

/**
 * The room being inspected as a prior on what the scene models report: items that do not belong
 * in it (a bed in a bathroom, a toilet in a kitchen) are dropped unless the detector is very sure,
 * and the items a room usually has are listed first. The defect model is not affected: it only
 * ever judges walls, floors and ceilings.
 */
object RoomPrior {
    /** A detector box this sure is kept even in a room where its item is unlikely. */
    const val SURE_SCORE = 0.8f

    fun unlikely(room: RoomKind): Set<SceneItem> = when (room) {
        RoomKind.KITCHEN -> setOf(SceneItem.BED, SceneItem.SOFA, SceneItem.TOILET, SceneItem.BATHTUB)
        RoomKind.BATHROOM -> setOf(
            SceneItem.BED, SceneItem.SOFA, SceneItem.TV, SceneItem.REFRIGERATOR, SceneItem.OVEN,
            SceneItem.MICROWAVE, SceneItem.TABLE,
        )
        RoomKind.BEDROOM -> setOf(SceneItem.TOILET, SceneItem.BATHTUB, SceneItem.OVEN)
        RoomKind.LIVING -> setOf(SceneItem.TOILET, SceneItem.BATHTUB)
        RoomKind.BALCONY -> setOf(
            SceneItem.BED, SceneItem.SOFA, SceneItem.TOILET, SceneItem.BATHTUB, SceneItem.TV,
            SceneItem.OVEN, SceneItem.MICROWAVE, SceneItem.REFRIGERATOR,
        )
    }

    fun likely(room: RoomKind): List<SceneItem> = when (room) {
        RoomKind.KITCHEN -> listOf(SceneItem.SINK, SceneItem.OVEN, SceneItem.MICROWAVE, SceneItem.REFRIGERATOR, SceneItem.CABINET)
        RoomKind.BATHROOM -> listOf(SceneItem.TOILET, SceneItem.SINK, SceneItem.MIRROR, SceneItem.BATHTUB)
        RoomKind.BEDROOM -> listOf(SceneItem.BED, SceneItem.CABINET, SceneItem.WINDOW)
        RoomKind.LIVING -> listOf(SceneItem.SOFA, SceneItem.TV, SceneItem.TABLE, SceneItem.CHAIR, SceneItem.DOOR, SceneItem.WINDOW)
        RoomKind.BALCONY -> listOf(SceneItem.DOOR, SceneItem.PLANT)
    }

    fun apply(summary: SceneSummary, room: RoomKind?): SceneSummary {
        if (room == null) return summary
        val bad = unlikely(room)
        val objects = summary.objects.filter { it.item !in bad || it.score >= SURE_SCORE }
        val sureItems = objects.map { it.item }.toSet()
        val items = summary.items.filter { it !in bad || it in sureItems }
        val order = likely(room)
        // Detected objects stay first; among the rest, items this room usually has come before others.
        val (detected, rest) = items.partition { it in sureItems }
        val sortedRest = rest.sortedBy { item -> if (item.structural) Int.MAX_VALUE else order.indexOf(item).let { if (it < 0) order.size else it } }
        return SceneSummary(detected + sortedRest, objects)
    }
}
