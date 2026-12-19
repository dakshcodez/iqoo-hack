package com.gharparakh.room3d

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/** A projected point: screen pixels and its distance from the camera (larger is further). */
data class ScreenPoint(val x: Float, val y: Float, val depth: Double)

/**
 * A perspective camera orbiting a point, for drawing a room on a Compose Canvas without a 3D
 * engine. Room frame: x, y on the floor, z up. [yaw] turns around the vertical axis, [pitch] is
 * the angle above the horizon, both in radians. [distance] is in metres.
 */
data class OrbitCamera(
    val target: Vec3,
    val yaw: Double,
    val pitch: Double,
    val distance: Double,
    val fovY: Double = Math.toRadians(45.0),
) {
    /** Camera position in the room frame. */
    val eye: Vec3
        get() = Vec3(
            target.x + distance * cos(pitch) * cos(yaw),
            target.y + distance * cos(pitch) * sin(yaw),
            target.z + distance * sin(pitch),
        )

    /**
     * Projects [p] onto a [width] x [height] view, or null if it is behind the camera (or too
     * close to it to draw).
     */
    fun project(p: Vec3, width: Float, height: Float): ScreenPoint? {
        val e = eye
        // Camera basis: forward towards the target, right on the horizon, up completing the frame.
        val f = normalise(target - e)
        val r = normalise(cross(f, Vec3(0.0, 0.0, 1.0)))
        val u = cross(r, f)
        val d = p - e
        val depth = dot(d, f)
        if (depth < NEAR) return null
        val focal = (height / 2.0) / tan(fovY / 2)
        val sx = width / 2.0 + dot(d, r) / depth * focal
        val sy = height / 2.0 - dot(d, u) / depth * focal
        return ScreenPoint(sx.toFloat(), sy.toFloat(), depth)
    }

    fun orbit(dYaw: Double, dPitch: Double) = copy(
        yaw = yaw + dYaw,
        pitch = (pitch + dPitch).coerceIn(MIN_PITCH, MAX_PITCH),
    )

    fun zoom(factor: Double, minDistance: Double, maxDistance: Double) =
        copy(distance = (distance / factor).coerceIn(minDistance, maxDistance))

    companion object {
        const val NEAR = 0.05
        val MIN_PITCH = Math.toRadians(5.0)
        val MAX_PITCH = Math.toRadians(89.0)

        /** A three-quarter view that fits [g] in the frame. */
        fun framing(g: RoomGeometry): OrbitCamera {
            val minX = g.corners.minOf { it.x }
            val maxX = g.corners.maxOf { it.x }
            val minY = g.corners.minOf { it.y }
            val maxY = g.corners.maxOf { it.y }
            val span = max(max(maxX - minX, maxY - minY), g.ceilingHeight)
            return OrbitCamera(
                target = Vec3((minX + maxX) / 2, (minY + maxY) / 2, g.ceilingHeight / 2),
                yaw = Math.toRadians(-60.0),
                pitch = Math.toRadians(35.0),
                distance = span * 2.2,
            )
        }

        fun dot(a: Vec3, b: Vec3) = a.x * b.x + a.y * b.y + a.z * b.z
        fun cross(a: Vec3, b: Vec3) = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
        fun normalise(a: Vec3): Vec3 {
            val l = kotlin.math.sqrt(dot(a, a))
            return if (l == 0.0) a else a * (1.0 / l)
        }
    }
}
