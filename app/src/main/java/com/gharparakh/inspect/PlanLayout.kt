package com.gharparakh.inspect

import kotlin.math.ceil
import kotlin.math.sqrt

/** A rectangle on the plan, in plan units: x and y run 0..1 across the whole plan. */
data class PlanRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h

    fun contains(px: Float, py: Float): Boolean = px in x..right && py in y..bottom

    /** The point moved inside this rectangle, [margin] (a fraction of the rectangle) from its edges. */
    fun clamp(px: Float, py: Float, margin: Float = 0.08f): Pair<Float, Float> =
        px.coerceIn(x + w * margin, right - w * margin) to py.coerceIn(y + h * margin, bottom - h * margin)
}

/**
 * The schematic floor plan (ARCHITECTURE.md, SpatialPin): one rectangle per room, in the
 * inspection's room order, laid out in a grid. It is not to scale and not the flat's real
 * layout; it gives each finding a place the reader can see at a glance.
 *
 * Pure and deterministic on purpose: the app draws it from the database and the PDF draws it
 * from report.json's room list, and both must put the same rooms and pins in the same places.
 * Pins are stored on the finding as plan coordinates (0..1 across the whole plan).
 */
object PlanLayout {
    /** Width over height of one room cell. */
    const val CELL_ASPECT = 1.3f

    fun columns(rooms: Int): Int = when {
        rooms <= 1 -> 1
        rooms <= 4 -> 2
        else -> 3
    }

    fun rows(rooms: Int): Int = if (rooms <= 0) 1 else ceil(rooms / columns(rooms).toDouble()).toInt()

    /** Width over height of the whole plan, for drawing it without distortion. */
    fun aspect(rooms: Int): Float = columns(rooms) * CELL_ASPECT / rows(rooms)

    /** The room rectangles, in room order. A short last row is stretched to the full width. */
    fun rooms(count: Int): List<PlanRect> {
        if (count <= 0) return emptyList()
        val cols = columns(count)
        val rows = rows(count)
        val h = 1f / rows
        return List(count) { i ->
            val row = i / cols
            val inRow = if (row == rows - 1) count - row * cols else cols
            val w = 1f / inRow
            PlanRect((i - row * cols) * w, row * h, w, h)
        }
    }

    /** Index of the room under a plan point, or null. */
    fun roomAt(rects: List<PlanRect>, x: Float, y: Float): Int? = rects.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 }

    /**
     * Where an unplaced finding is drawn: the [index]-th of [count] unplaced findings of a room,
     * on a small grid in the lower part of the room, clear of the room name at the top.
     */
    fun defaultSpot(room: PlanRect, index: Int, count: Int): Pair<Float, Float> {
        val perRow = ceil(sqrt(count.coerceAtLeast(1).toDouble())).toInt()
        val rows = ceil(count.coerceAtLeast(1) / perRow.toDouble()).toInt()
        val col = index % perRow
        val row = index / perRow
        // Inside 8% side margins, and between 32% (below the name) and 92% of the room's height.
        val x = room.x + room.w * (0.08f + 0.84f * (col + 0.5f) / perRow)
        val y = room.y + room.h * (0.32f + 0.6f * (row + 0.5f) / rows)
        return x to y
    }

    /** A finding as the plan needs it, from the database or from report.json. */
    data class PinInput(val roomIndex: Int, val planX: Float?, val planY: Float?)

    /** A pin to draw: [number] matches the finding's number in the report and the PDF. */
    data class Pin(val number: Int, val x: Float, val y: Float, val placed: Boolean)

    /**
     * Pins for findings already in report order: room by room in room order, and by time within
     * a room (the PDF numbers them the same way). Findings with no room index are left out.
     */
    fun pins(rects: List<PlanRect>, findings: List<PinInput>): List<Pin> {
        val unplacedCount = findings.filter { it.planX == null || it.planY == null }.groupingBy { it.roomIndex }.eachCount()
        val seen = HashMap<Int, Int>()
        return findings.mapIndexedNotNull { i, f ->
            val rect = rects.getOrNull(f.roomIndex) ?: return@mapIndexedNotNull null
            if (f.planX != null && f.planY != null) {
                Pin(i + 1, f.planX, f.planY, placed = true)
            } else {
                val k = seen.getOrDefault(f.roomIndex, 0).also { seen[f.roomIndex] = it + 1 }
                val (x, y) = defaultSpot(rect, k, unplacedCount.getValue(f.roomIndex))
                Pin(i + 1, x, y, placed = false)
            }
        }
    }

    /** Pin colour by finding type (ARGB), shared by the screen and the PDF. */
    fun colorFor(type: String): Int = when (type.lowercase()) {
        "crack" -> 0xFFD32F2F.toInt()
        "hollow_tile" -> 0xFF7B1FA2.toInt()
        "damp_patch" -> 0xFF1976D2.toInt()
        "uneven_surface" -> 0xFFEF6C00.toInt()
        "finish_defect" -> 0xFF00897B.toInt()
        else -> 0xFF546E7A.toInt()
    }
}
