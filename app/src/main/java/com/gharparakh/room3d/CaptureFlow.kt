package com.gharparakh.room3d

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class CaptureStep { FLOOR, CEILING, PINS }

/** A one-off message for the capture screen, from a tap that could not be used. */
enum class CaptureMessage { NO_FLOOR_HIT, NO_WALL_HIT, TOO_FEW, CROSSING, TOO_SMALL, TOO_LARGE, CEILING_RANGE }

data class CaptureState(
    val step: CaptureStep = CaptureStep.FLOOR,
    /** Floor corners tapped so far, in ARCore world metres (y up). */
    val worldCorners: List<Vec3> = emptyList(),
    /** The room once the outline is closed; its ceiling height changes in the ceiling step. */
    val geometry: RoomGeometry? = null,
    val frame: FloorFrame? = null,
    /** World height of the floor: the mean height of the tapped corners. */
    val floorY: Double = 0.0,
    /** True once a ceiling height was measured or typed, not just the default. */
    val ceilingSet: Boolean = false,
    val selectedFindingId: String? = null,
    val lastPinWall: Int? = null,
    val message: CaptureMessage? = null,
    val tracking: Boolean = false,
    val planeCount: Int = 0,
)

/**
 * The steps of AR room capture, without ARCore: floor corners, then the ceiling, then optional
 * wall pins. The renderer turns taps into world points and rays and hands them in here, from the
 * GL thread; the screen reads [state]. Updates are atomic, so the two threads can share it.
 */
class CaptureFlow(initial: CaptureState = CaptureState()) {
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<CaptureState> = _state

    fun setTracking(tracking: Boolean, planeCount: Int) =
        _state.update { if (it.tracking == tracking && it.planeCount == planeCount) it else it.copy(tracking = tracking, planeCount = planeCount) }

    fun floorTapMissed() = _state.update { it.copy(message = CaptureMessage.NO_FLOOR_HIT) }

    fun addCorner(world: Vec3) = _state.update {
        if (it.step != CaptureStep.FLOOR) it else it.copy(worldCorners = it.worldCorners + world, message = null)
    }

    fun undoCorner() = _state.update {
        if (it.step != CaptureStep.FLOOR) it else it.copy(worldCorners = it.worldCorners.dropLast(1), message = null)
    }

    /** Closes the outline. Stays on the floor step with a message if the outline is not a usable room. */
    fun closeRoom() = _state.update { s ->
        if (s.step != CaptureStep.FLOOR) return@update s
        if (s.worldCorners.size < 3) return@update s.copy(message = CaptureMessage.TOO_FEW)
        val floorY = s.worldCorners.sumOf { it.y } / s.worldCorners.size
        val (g, frame) = RoomGeometry.fromFloorPoints(s.worldCorners.map { Corner(it.x, -it.z) }, DEFAULT_CEILING_M)
        val problem = g.problems().firstOrNull()
        val message = when (problem) {
            GeometryProblem.TOO_FEW_CORNERS -> CaptureMessage.TOO_FEW
            GeometryProblem.SELF_INTERSECTING -> CaptureMessage.CROSSING
            GeometryProblem.TOO_SMALL -> CaptureMessage.TOO_SMALL
            GeometryProblem.TOO_LARGE -> CaptureMessage.TOO_LARGE
            else -> null
        }
        if (message != null) s.copy(message = message)
        else s.copy(step = CaptureStep.CEILING, geometry = g, frame = frame, floorY = floorY, message = null)
    }

    /** Ceiling height from a ray in world coordinates, aimed at the top of a wall. */
    fun ceilingRay(origin: Vec3, direction: Vec3) = _state.update { s ->
        val g = s.geometry ?: return@update s
        val frame = s.frame ?: return@update s
        if (s.step != CaptureStep.CEILING) return@update s
        val h = RoomRaycast.ceilingFrom(g, frame.worldToRoom(origin, s.floorY), frame.worldDirToRoom(direction))
            ?: return@update s.copy(message = CaptureMessage.NO_WALL_HIT)
        withCeiling(s, h)
    }

    /** Ceiling height from a detected ceiling plane at world height [worldY]. */
    fun ceilingPlane(worldY: Double) = _state.update { s ->
        if (s.step != CaptureStep.CEILING || s.geometry == null) s else withCeiling(s, worldY - s.floorY)
    }

    /** Ceiling height typed by the user, in metres. False if out of range. */
    fun typeCeiling(height: Double): Boolean {
        var ok = false
        _state.update { s ->
            if (s.step != CaptureStep.CEILING || s.geometry == null) return@update s
            val next = withCeiling(s, height)
            ok = next.message == null
            next
        }
        return ok
    }

    private fun withCeiling(s: CaptureState, h: Double): CaptureState =
        if (h !in RoomGeometry.MIN_CEILING_M..RoomGeometry.MAX_CEILING_M) s.copy(message = CaptureMessage.CEILING_RANGE)
        else s.copy(geometry = s.geometry!!.copy(ceilingHeight = h), ceilingSet = true, message = null)

    fun toPins() = _state.update { if (it.step == CaptureStep.CEILING && it.ceilingSet) it.copy(step = CaptureStep.PINS, message = null) else it }

    fun selectFinding(id: String?) = _state.update { it.copy(selectedFindingId = id, message = null) }

    /** Pins the selected finding where a world ray meets a wall. */
    fun pinRay(origin: Vec3, direction: Vec3) = _state.update { s ->
        val g = s.geometry ?: return@update s
        val frame = s.frame ?: return@update s
        val id = s.selectedFindingId ?: return@update s
        if (s.step != CaptureStep.PINS) return@update s
        val pin = RoomRaycast.pinFor(g, id, frame.worldToRoom(origin, s.floorY), frame.worldDirToRoom(direction))
            ?: return@update s.copy(message = CaptureMessage.NO_WALL_HIT)
        s.copy(geometry = g.withPin(pin), lastPinWall = pin.wall, message = null)
    }

    /** World position of a room-frame point, for drawing in AR. */
    fun toWorld(s: CaptureState, p: Vec3): Vec3? {
        val frame = s.frame ?: return null
        val c = frame.toWorld(Corner(p.x, p.y))
        return Vec3(c.x, s.floorY + p.z, -c.y)
    }

    companion object {
        /** Only drawn until a height is measured or typed; the flow does not move on without one. */
        const val DEFAULT_CEILING_M = 2.7
    }
}
