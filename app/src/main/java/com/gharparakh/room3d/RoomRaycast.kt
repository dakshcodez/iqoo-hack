package com.gharparakh.room3d

import kotlin.math.abs
import kotlin.math.sqrt

/** Where a ray meets a wall: [along] metres from the wall's start, [height] above the floor, [distance] along the ray. */
data class WallHit(val wall: Int, val along: Double, val height: Double, val distance: Double)

/**
 * Ray casting against the room's own walls, in the room frame (x, y on the floor, z up).
 *
 * Plain walls rarely give ARCore a vertical plane to hit, so a wall tap is placed by casting the
 * camera ray against the walls of the outline the user already traced. The same cast measures the
 * ceiling: aim at the line where a wall meets the ceiling, and the height of the hit is the
 * ceiling height.
 */
object RoomRaycast {

    /**
     * The nearest wall in front of the ray. With [ceiling] set, hits above it or below the floor
     * are ignored; with null, the walls are taken as infinitely tall (for measuring the ceiling).
     */
    fun hitWall(geometry: RoomGeometry, origin: Vec3, direction: Vec3, ceiling: Double? = geometry.ceilingHeight): WallHit? {
        var best: WallHit? = null
        for (wall in geometry.walls) {
            val wx = wall.end.x - wall.start.x
            val wy = wall.end.y - wall.start.y
            val len = wall.length
            if (len == 0.0) continue
            // Normal of the wall's vertical plane, on the floor.
            val nx = -wy
            val ny = wx
            val denom = nx * direction.x + ny * direction.y
            if (abs(denom) < 1e-9) continue
            val t = (nx * (wall.start.x - origin.x) + ny * (wall.start.y - origin.y)) / denom
            if (t <= 1e-6) continue
            val p = origin + direction * t
            val along = ((p.x - wall.start.x) * wx + (p.y - wall.start.y) * wy) / len
            if (along < -EDGE_SLACK || along > len + EDGE_SLACK) continue
            if (ceiling != null && (p.z < -EDGE_SLACK || p.z > ceiling + EDGE_SLACK)) continue
            if (best == null || t < best.distance) {
                best = WallHit(wall.index, along.coerceIn(0.0, len), if (ceiling != null) p.z.coerceIn(0.0, ceiling) else p.z, t)
            }
        }
        return best
    }

    /** A pin for [findingId] where the ray meets a wall, or null if it meets none. */
    fun pinFor(geometry: RoomGeometry, findingId: String, origin: Vec3, direction: Vec3): WallPin? =
        hitWall(geometry, origin, direction)?.let { WallPin(findingId, it.wall, it.along, it.height) }

    /** Ceiling height from a ray aimed at the top of a wall, or null if it misses every wall. */
    fun ceilingFrom(geometry: RoomGeometry, origin: Vec3, direction: Vec3): Double? =
        hitWall(geometry, origin, direction, ceiling = null)?.height

    /** A small tolerance so a tap right on a corner or edge still counts, in metres. */
    private const val EDGE_SLACK = 0.05
}

/**
 * Column-major 4x4 matrices, as ARCore and OpenGL hand them out, for turning a screen tap into
 * a world ray without android.opengl (so it runs on the JVM).
 */
object Mat4 {

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (col in 0 until 4) for (row in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + row] * b[col * 4 + k]
            r[col * 4 + row] = s
        }
        return r
    }

    /** Inverse of a 4x4 matrix, or null if it is singular. Cofactor expansion in doubles. */
    fun invert(m: FloatArray): FloatArray? {
        val a = DoubleArray(16) { m[it].toDouble() }
        val inv = DoubleArray(16)
        inv[0] = a[5] * a[10] * a[15] - a[5] * a[11] * a[14] - a[9] * a[6] * a[15] + a[9] * a[7] * a[14] + a[13] * a[6] * a[11] - a[13] * a[7] * a[10]
        inv[4] = -a[4] * a[10] * a[15] + a[4] * a[11] * a[14] + a[8] * a[6] * a[15] - a[8] * a[7] * a[14] - a[12] * a[6] * a[11] + a[12] * a[7] * a[10]
        inv[8] = a[4] * a[9] * a[15] - a[4] * a[11] * a[13] - a[8] * a[5] * a[15] + a[8] * a[7] * a[13] + a[12] * a[5] * a[11] - a[12] * a[7] * a[9]
        inv[12] = -a[4] * a[9] * a[14] + a[4] * a[10] * a[13] + a[8] * a[5] * a[14] - a[8] * a[6] * a[13] - a[12] * a[5] * a[10] + a[12] * a[6] * a[9]
        inv[1] = -a[1] * a[10] * a[15] + a[1] * a[11] * a[14] + a[9] * a[2] * a[15] - a[9] * a[3] * a[14] - a[13] * a[2] * a[11] + a[13] * a[3] * a[10]
        inv[5] = a[0] * a[10] * a[15] - a[0] * a[11] * a[14] - a[8] * a[2] * a[15] + a[8] * a[3] * a[14] + a[12] * a[2] * a[11] - a[12] * a[3] * a[10]
        inv[9] = -a[0] * a[9] * a[15] + a[0] * a[11] * a[13] + a[8] * a[1] * a[15] - a[8] * a[3] * a[13] - a[12] * a[1] * a[11] + a[12] * a[3] * a[9]
        inv[13] = a[0] * a[9] * a[14] - a[0] * a[10] * a[13] - a[8] * a[1] * a[14] + a[8] * a[2] * a[13] + a[12] * a[1] * a[10] - a[12] * a[2] * a[9]
        inv[2] = a[1] * a[6] * a[15] - a[1] * a[7] * a[14] - a[5] * a[2] * a[15] + a[5] * a[3] * a[14] + a[13] * a[2] * a[7] - a[13] * a[3] * a[6]
        inv[6] = -a[0] * a[6] * a[15] + a[0] * a[7] * a[14] + a[4] * a[2] * a[15] - a[4] * a[3] * a[14] - a[12] * a[2] * a[7] + a[12] * a[3] * a[6]
        inv[10] = a[0] * a[5] * a[15] - a[0] * a[7] * a[13] - a[4] * a[1] * a[15] + a[4] * a[3] * a[13] + a[12] * a[1] * a[7] - a[12] * a[3] * a[5]
        inv[14] = -a[0] * a[5] * a[14] + a[0] * a[6] * a[13] + a[4] * a[1] * a[14] - a[4] * a[2] * a[13] - a[12] * a[1] * a[6] + a[12] * a[2] * a[5]
        inv[3] = -a[1] * a[6] * a[11] + a[1] * a[7] * a[10] + a[5] * a[2] * a[11] - a[5] * a[3] * a[10] - a[9] * a[2] * a[7] + a[9] * a[3] * a[6]
        inv[7] = a[0] * a[6] * a[11] - a[0] * a[7] * a[10] - a[4] * a[2] * a[11] + a[4] * a[3] * a[10] + a[8] * a[2] * a[7] - a[8] * a[3] * a[6]
        inv[11] = -a[0] * a[5] * a[11] + a[0] * a[7] * a[9] + a[4] * a[1] * a[11] - a[4] * a[3] * a[9] - a[8] * a[1] * a[7] + a[8] * a[3] * a[5]
        inv[15] = a[0] * a[5] * a[10] - a[0] * a[6] * a[9] - a[4] * a[1] * a[10] + a[4] * a[2] * a[9] + a[8] * a[1] * a[6] - a[8] * a[2] * a[5]
        val det = a[0] * inv[0] + a[1] * inv[4] + a[2] * inv[8] + a[3] * inv[12]
        if (abs(det) < 1e-12) return null
        return FloatArray(16) { (inv[it] / det).toFloat() }
    }

    /** Multiplies (x, y, z, 1) by [m] and divides by w. */
    fun transformPoint(m: FloatArray, x: Double, y: Double, z: Double): Vec3? {
        val rx = m[0] * x + m[4] * y + m[8] * z + m[12]
        val ry = m[1] * x + m[5] * y + m[9] * z + m[13]
        val rz = m[2] * x + m[6] * y + m[10] * z + m[14]
        val rw = m[3] * x + m[7] * y + m[11] * z + m[15]
        if (abs(rw) < 1e-12) return null
        return Vec3(rx / rw, ry / rw, rz / rw)
    }

    /**
     * The world ray through screen pixel ([px], [py]) of a [width] x [height] view, given the
     * camera's view and projection matrices. Returns (origin, unit direction) in world coordinates.
     */
    fun screenRay(view: FloatArray, projection: FloatArray, px: Float, py: Float, width: Int, height: Int): Pair<Vec3, Vec3>? {
        val inv = invert(multiply(projection, view)) ?: return null
        val nx = 2.0 * px / width - 1.0
        val ny = 1.0 - 2.0 * py / height
        val near = transformPoint(inv, nx, ny, -1.0) ?: return null
        val far = transformPoint(inv, nx, ny, 1.0) ?: return null
        val d = far - near
        val len = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
        if (len == 0.0) return null
        return near to d * (1.0 / len)
    }
}
