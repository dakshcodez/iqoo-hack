package com.gharparakh.inspect

import kotlin.math.cos
import kotlin.math.sin

/**
 * Orbit camera for the 3D view of the schematic floor plan. Pure math, no Android types, so it
 * is unit-tested on the JVM.
 *
 * World space: x runs across the plan (0..[aspect]), z runs down the plan (0..1), y is up. The
 * plan itself stays the schematic of [PlanLayout]: one box per room, not to scale.
 */
class PlanProjection(
    /** Plan width over height ([PlanLayout.aspect]). */
    val aspect: Float,
    /** Rotation around the vertical axis, radians. */
    val yaw: Float,
    /** Tilt down from the horizon, radians (0 = side view, pi/2 = straight down). */
    val pitch: Float,
    /** Scale multiplier from pinch zoom. */
    val zoom: Float,
    val viewWidth: Float,
    val viewHeight: Float,
) {
    /** A projected point: screen x and y in pixels, and its depth (larger is farther). */
    data class P(val x: Float, val y: Float, val depth: Float)

    private val cy = cos(yaw)
    private val sy = sin(yaw)
    private val cp = cos(pitch)
    private val sp = sin(pitch)
    private val centreX = aspect / 2f
    private val centreZ = 0.5f
    /** Camera distance in plan units: enough for mild perspective without distortion. */
    private val distance = 2.6f * maxOf(aspect, 1f)
    private val scale = minOf(viewWidth, viewHeight * 1.25f) * 0.78f * zoom / maxOf(aspect, 1f)

    /** World point to screen. */
    fun project(x: Float, y: Float, z: Float): P {
        // Centre, then yaw around y.
        val dx = x - centreX
        val dz = z - centreZ
        val rx = dx * cy - dz * sy
        val rz = dx * sy + dz * cy
        // Pitch around x: the camera stands at the bottom edge of the plan looking down at it, so
        // the plan keeps its 2D orientation (the top row of rooms is at the back).
        val ry = y * cp - rz * sp
        val depth = -rz * cp - y * sp
        val f = distance / (distance + depth)
        return P(viewWidth / 2f + rx * scale * f, viewHeight * 0.56f - ry * scale * f, depth)
    }

    /** Plan point (0..1 across, 0..1 down) at height [y] to screen. */
    fun plan(px: Float, py: Float, y: Float = 0f): P = project(px * aspect, y, py)

    companion object {
        const val DEFAULT_YAW = -0.55f
        const val DEFAULT_PITCH = 0.85f
        const val MIN_PITCH = 0.35f
        const val MAX_PITCH = 1.45f
        const val MIN_ZOOM = 0.6f
        const val MAX_ZOOM = 2.5f
    }
}

/** Which face of a room a finding sits on in the 3D plan. */
enum class PinSurface { FLOOR, WALL, CEILING }

/**
 * Where a finding is drawn in the 3D plan: on the surface it was found on. Pure, so it is tested
 * on the JVM. The 2D plan point stays the source; wall findings move to the nearest wall of their
 * room and ceiling findings to the top of the walls.
 */
object PinPlacement {
    /** Wall height of the 3D plan in plan units; must match Plan3DView. */
    const val WALL_HEIGHT = 0.16f

    /**
     * The surface from the finding's free-text surface label (English or Hindi words), else from
     * its type: hollow tiles and uneven floors are floor findings, cracks, damp and flaking are
     * wall findings unless the label says ceiling or floor.
     */
    fun surfaceOf(type: String, label: String?): PinSurface {
        val l = label?.lowercase().orEmpty()
        return when {
            listOf("ceiling", "chhat", "chat", "छत").any { it in l } -> PinSurface.CEILING
            listOf("floor", "farsh", "फ़र्श", "फर्श", "tile").any { it in l } -> PinSurface.FLOOR
            listOf("wall", "deewar", "diwar", "दीवार").any { it in l } -> PinSurface.WALL
            type.lowercase() in setOf("hollow_tile", "uneven_surface") -> PinSurface.FLOOR
            type.lowercase() in setOf("crack", "damp_patch", "finish_defect") -> PinSurface.WALL
            else -> PinSurface.FLOOR
        }
    }

    /** A pin's 3D anchor: plan x and y (0..1) and height. */
    data class Anchor(val x: Float, val y: Float, val height: Float)

    fun anchor(room: PlanRect, x: Float, y: Float, surface: PinSurface, inset: Float = 0.012f): Anchor = when (surface) {
        PinSurface.FLOOR -> Anchor(x, y, 0f)
        PinSurface.CEILING -> Anchor(x, y, WALL_HEIGHT)
        PinSurface.WALL -> {
            val left = x - room.x
            val right = room.right - x
            val top = y - room.y
            val bottom = room.bottom - y
            when (minOf(left, right, top, bottom)) {
                left -> Anchor(room.x + inset, y, WALL_HEIGHT / 2f)
                right -> Anchor(room.right - inset, y, WALL_HEIGHT / 2f)
                top -> Anchor(x, room.y + inset, WALL_HEIGHT / 2f)
                else -> Anchor(x, room.bottom - inset, WALL_HEIGHT / 2f)
            }
        }
    }
}
