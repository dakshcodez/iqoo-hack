package com.gharparakh.room3d.photo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Perspective views cut from a 360 photo, so the surface model sees undistorted frames like the
 * phone camera's, not the stretched equirectangular image. Pure maths, tested on the JVM.
 */
data class PanoView(val yawRad: Double, val pitchRad: Double, val fovRad: Double, val size: Int) {
    private val f = (size / 2.0) / tan(fovRad / 2)
    private val cy = cos(yawRad); private val sy = sin(yawRad)
    private val cp = cos(pitchRad); private val sp = sin(pitchRad)

    /** Unit direction (room coordinates, as [PanoGeometry.direction]) through view pixel (px, py). */
    fun direction(px: Double, py: Double): DoubleArray {
        // Camera space: x right, y up, z forward.
        val x = px - size / 2.0
        val y = size / 2.0 - py
        val z = f
        // Pitch (look up), then yaw.
        val y1 = y * cp + z * sp
        val z1 = -y * sp + z * cp
        val dx = x * cy + z1 * sy
        val dz = -x * sy + z1 * cy
        val n = sqrt(dx * dx + y1 * y1 + dz * dz)
        return doubleArrayOf(dx / n, y1 / n, dz / n)
    }

    /** The 360 photo point (u, v in 0..1) seen through view pixel (px, py). */
    fun photoPoint(px: Double, py: Double): Pair<Float, Float> {
        val d = direction(px, py)
        val lon = atan2(d[0], d[2])
        val lat = asin(d[1].coerceIn(-1.0, 1.0))
        return ((lon / (2 * PI) + 0.5).toFloat()) to ((0.5 - lat / PI).toFloat())
    }

    companion object {
        /**
         * Views covering the walls, floor and ceiling: rows of pitch with enough yaw steps that
         * neighbouring views overlap. 60 degree views with a 3 x 3 tile grid give tiles of about
         * 20 degrees, close to a tile of the live camera's grid.
         */
        fun cover(size: Int = 672, fovDeg: Double = 60.0): List<PanoView> {
            val fov = Math.toRadians(fovDeg)
            val rows = listOf(-55.0 to 6, -15.0 to 8, 25.0 to 8, 62.0 to 6)
            return rows.flatMap { (pitch, n) ->
                (0 until n).map { k -> PanoView(2 * PI * k / n, Math.toRadians(pitch), fov, size) }
            }
        }
    }
}

/** One defect found in the 360 photo and placed in the room. */
data class PanoDefect(
    val cls: String,
    val score: Float,
    /** Photo point of the tile centre, 0..1. */
    val u: Float,
    val v: Float,
    val hit: PanoRoom.Hit,
)

object PanoMerge {
    /** Hits of one class closer than this (metres) are one defect: neighbouring and overlapping views see the same spot. */
    const val SAME_SPOT_M = 0.35

    /** Keeps the strongest hit of each spot, strongest first. */
    fun merge(found: List<PanoDefect>): List<PanoDefect> {
        val kept = mutableListOf<PanoDefect>()
        for (d in found.sortedByDescending { it.score }) {
            val dup = kept.any { k ->
                k.cls == d.cls && run {
                    val dx = k.hit.x - d.hit.x; val dy = k.hit.y - d.hit.y; val dz = k.hit.z - d.hit.z
                    sqrt(dx * dx + dy * dy + dz * dz) < SAME_SPOT_M
                }
            }
            if (!dup) kept += d
        }
        return kept
    }

    /** Surfaces each class is judged on, as the live camera does (SurfaceFilter). */
    fun allowed(cls: String, surface: RoomSurface): Boolean = when (cls) {
        "crack" -> true
        else -> surface == RoomSurface.WALL || surface == RoomSurface.CEILING
    }
}
