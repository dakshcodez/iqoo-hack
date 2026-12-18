package com.gharparakh.room3d

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** How a room's shape was measured. */
@Serializable
enum class GeometrySource {
    @SerialName("ar") AR,
    @SerialName("manual") MANUAL,
}

/** A floor corner in metres, in the room's own frame: corner 0 at the origin, wall 0 along +x. */
@Serializable
data class Corner(val x: Double, val y: Double)

/**
 * A finding pinned on a wall. Wall [wall] runs from corner [wall] to the next corner; [along] is
 * metres from that wall's start and [height] metres above the floor.
 */
@Serializable
data class WallPin(
    @SerialName("finding_id") val findingId: String,
    val wall: Int,
    val along: Double,
    val height: Double,
)

/** One wall of the room, from [start] to [end] on the floor. */
data class Wall(val index: Int, val start: Corner, val end: Corner) {
    val length: Double get() = hypot(end.x - start.x, end.y - start.y)

    /** The point [along] metres from [start], on the floor. */
    fun pointAt(along: Double): Corner {
        val t = if (length == 0.0) 0.0 else along / length
        return Corner(start.x + (end.x - start.x) * t, start.y + (end.y - start.y) * t)
    }
}

/** A point in metres. In the room's frame x and y lie on the floor and z points up. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
}

/**
 * The shape of one room: its floor outline, its ceiling height and findings pinned on its walls.
 * Pure Kotlin, so the maths is tested on the JVM. Stored per room and written into report.json as
 * the room's optional `room_geometry`, which the report signature covers.
 *
 * The outline is counter-clockwise seen from above. Measured sizes are estimates: AR tracking drifts
 * and a tape measure has its own error. The app says so where it shows them.
 */
@Serializable
data class RoomGeometry(
    val version: Int = VERSION,
    val source: GeometrySource,
    val corners: List<Corner>,
    @SerialName("ceiling_height") val ceilingHeight: Double,
    val pins: List<WallPin> = emptyList(),
) {
    val walls: List<Wall>
        get() = corners.indices.map { i -> Wall(i, corners[i], corners[(i + 1) % corners.size]) }

    /** Floor area in square metres (shoelace formula). */
    val area: Double get() = abs(signedArea(corners))

    /** Length of all walls together, in metres. */
    val perimeter: Double get() = walls.sumOf { it.length }

    /** The 3D position of a pin in the room's frame, or null if it names a wall that does not exist. */
    fun pinPosition(pin: WallPin): Vec3? {
        val wall = walls.getOrNull(pin.wall) ?: return null
        val p = wall.pointAt(pin.along)
        return Vec3(p.x, p.y, pin.height)
    }

    /** Adds or moves the pin for [pin]'s finding. Each finding has at most one pin. */
    fun withPin(pin: WallPin): RoomGeometry = copy(pins = pins.filterNot { it.findingId == pin.findingId } + pin)

    fun withoutPin(findingId: String): RoomGeometry = copy(pins = pins.filterNot { it.findingId == findingId })

    /** Problems that make the geometry unusable, empty if it is fine. */
    fun problems(): List<GeometryProblem> = buildList {
        if (corners.size < 3) add(GeometryProblem.TOO_FEW_CORNERS)
        if (corners.size >= 3 && isSelfIntersecting(corners)) add(GeometryProblem.SELF_INTERSECTING)
        if (corners.size >= 3 && area < MIN_AREA_M2) add(GeometryProblem.TOO_SMALL)
        if (walls.any { it.length > MAX_WALL_M }) add(GeometryProblem.TOO_LARGE)
        if (ceilingHeight !in MIN_CEILING_M..MAX_CEILING_M) add(GeometryProblem.CEILING_OUT_OF_RANGE)
        if (pins.any { p -> walls.getOrNull(p.wall).let { it == null || p.along !in 0.0..it.length } || p.height !in 0.0..ceilingHeight }) {
            add(GeometryProblem.PIN_OFF_WALL)
        }
    }

    companion object {
        const val VERSION = 1
        const val MIN_AREA_M2 = 0.5
        const val MAX_WALL_M = 30.0
        const val MIN_CEILING_M = 1.8
        const val MAX_CEILING_M = 6.0

        /** A rectangular room from tape-measured sizes. Wall 0 is the length, wall 1 the width. */
        fun rectangle(length: Double, width: Double, height: Double, source: GeometrySource = GeometrySource.MANUAL) =
            RoomGeometry(
                source = source,
                corners = listOf(Corner(0.0, 0.0), Corner(length, 0.0), Corner(length, width), Corner(0.0, width)),
                ceilingHeight = height,
            )

        /**
         * Builds the room frame from floor corners tapped in AR, given as (x, z) on the floor in
         * ARCore world metres. Corner 0 moves to the origin, wall 0 turns to lie along +x, and the
         * outline is made counter-clockwise. Returns the geometry and the transform used, so wall
         * taps made later in the same session land on the same walls.
         */
        fun fromFloorPoints(points: List<Corner>, ceilingHeight: Double, source: GeometrySource = GeometrySource.AR): Pair<RoomGeometry, FloorFrame> {
            require(points.size >= 3) { "need at least three corners" }
            // Make the order counter-clockwise first, keeping the first tapped corner first.
            val ordered = if (signedArea(points) < 0) listOf(points[0]) + points.drop(1).reversed() else points
            val frame = FloorFrame.fromFirstWall(ordered[0], ordered[1])
            val corners = ordered.map { frame.toRoom(it) }
            return RoomGeometry(source = source, corners = corners, ceilingHeight = ceilingHeight) to frame
        }

        fun signedArea(pts: List<Corner>): Double {
            if (pts.size < 3) return 0.0
            var s = 0.0
            for (i in pts.indices) {
                val a = pts[i]
                val b = pts[(i + 1) % pts.size]
                s += a.x * b.y - b.x * a.y
            }
            return s / 2
        }

        /** True if any two non-adjacent edges of the closed outline cross. */
        fun isSelfIntersecting(pts: List<Corner>): Boolean {
            val n = pts.size
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    if (j == i + 1 || (i == 0 && j == n - 1)) continue
                    if (segmentsCross(pts[i], pts[(i + 1) % n], pts[j], pts[(j + 1) % n])) return true
                }
            }
            return false
        }

        private fun segmentsCross(a: Corner, b: Corner, c: Corner, d: Corner): Boolean {
            fun orient(p: Corner, q: Corner, r: Corner) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
            val d1 = orient(c, d, a)
            val d2 = orient(c, d, b)
            val d3 = orient(a, b, c)
            val d4 = orient(a, b, d)
            return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
        }
    }
}

enum class GeometryProblem { TOO_FEW_CORNERS, SELF_INTERSECTING, TOO_SMALL, TOO_LARGE, CEILING_OUT_OF_RANGE, PIN_OFF_WALL }

/**
 * Maps floor points between AR world coordinates (x, z on the floor) and the room frame:
 * translate so [origin] is (0, 0), then rotate by [angle] so the first wall lies along +x.
 * ARCore's world is right-handed with y up, so looking down from above, world (x, -z) has the
 * same handedness as the room's (x, y). Callers pass world points as Corner(x, -z).
 */
data class FloorFrame(val origin: Corner, val angle: Double) {
    fun toRoom(p: Corner): Corner {
        val dx = p.x - origin.x
        val dy = p.y - origin.y
        val c = cos(-angle)
        val s = sin(-angle)
        return Corner(dx * c - dy * s, dx * s + dy * c)
    }

    fun toWorld(p: Corner): Corner {
        val c = cos(angle)
        val s = sin(angle)
        return Corner(origin.x + p.x * c - p.y * s, origin.y + p.x * s + p.y * c)
    }

    /** An ARCore world point (y up) in the room frame (z up), with the floor at world height [floorY]. */
    fun worldToRoom(p: Vec3, floorY: Double): Vec3 {
        val q = toRoom(Corner(p.x, -p.z))
        return Vec3(q.x, q.y, p.y - floorY)
    }

    /** An ARCore world direction in the room frame. Rotation only. */
    fun worldDirToRoom(d: Vec3): Vec3 {
        val c = cos(-angle)
        val s = sin(-angle)
        val dx = d.x
        val dy = -d.z
        return Vec3(dx * c - dy * s, dx * s + dy * c, d.y)
    }

    companion object {
        fun fromFirstWall(a: Corner, b: Corner) = FloorFrame(a, atan2(b.y - a.y, b.x - a.x))
    }
}

/** Tape-measured room sizes, checked against sensible ranges before they become a [RoomGeometry]. */
object ManualSize {
    val SIDE_RANGE = 1.0..15.0
    val HEIGHT_RANGE = RoomGeometry.MIN_CEILING_M..RoomGeometry.MAX_CEILING_M

    enum class Field { LENGTH, WIDTH, HEIGHT }

    /** Reads a number typed with a dot or a comma. Null if it is not a number. */
    fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    /** The fields that are missing or out of range. */
    fun invalidFields(length: String, width: String, height: String): Set<Field> = buildSet {
        if (parse(length)?.let { it in SIDE_RANGE } != true) add(Field.LENGTH)
        if (parse(width)?.let { it in SIDE_RANGE } != true) add(Field.WIDTH)
        if (parse(height)?.let { it in HEIGHT_RANGE } != true) add(Field.HEIGHT)
    }

    fun toGeometry(length: String, width: String, height: String): RoomGeometry? {
        if (invalidFields(length, width, height).isNotEmpty()) return null
        return RoomGeometry.rectangle(parse(length)!!, parse(width)!!, parse(height)!!)
    }
}
