package com.gharparakh.room3d.photo

/**
 * The taps that build a room from a 360 photo, in the order the screen asks for them. Pure, so the
 * screen's flow is tested on the JVM.
 *
 * 1. Reference: the top and the bottom of something of known height standing on the floor (a door
 *    is 2.1 m in most Indian flats; the user can change it). Gives the camera height.
 * 2. Ceiling: a point where a wall meets the floor and the point straight above it where the same
 *    wall meets the ceiling. Gives the ceiling height.
 * 3. Corners: every corner of the room, in order around it, at the floor line or the ceiling line
 *    (whichever is visible: furniture often hides the floor).
 */
data class PhotoRoomTaps(
    val refTop: Pair<Float, Float>? = null,
    val refBottom: Pair<Float, Float>? = null,
    val wallFloor: Pair<Float, Float>? = null,
    val wallCeiling: Pair<Float, Float>? = null,
    val corners: List<Pair<Float, Float>> = emptyList(),
    val refHeightM: Double = DOOR_M,
) {
    enum class Step { REF_TOP, REF_BOTTOM, WALL_FLOOR, WALL_CEILING, CORNERS }

    val step: Step get() = when {
        refTop == null -> Step.REF_TOP
        refBottom == null -> Step.REF_BOTTOM
        wallFloor == null -> Step.WALL_FLOOR
        wallCeiling == null -> Step.WALL_CEILING
        else -> Step.CORNERS
    }

    fun tap(u: Float, v: Float): PhotoRoomTaps = when (step) {
        Step.REF_TOP -> copy(refTop = u to v)
        Step.REF_BOTTOM -> copy(refBottom = u to v)
        Step.WALL_FLOOR -> copy(wallFloor = u to v)
        Step.WALL_CEILING -> copy(wallCeiling = u to v)
        Step.CORNERS -> copy(corners = corners + (u to v))
    }

    fun undo(): PhotoRoomTaps = when {
        corners.isNotEmpty() -> copy(corners = corners.dropLast(1))
        wallCeiling != null -> copy(wallCeiling = null)
        wallFloor != null -> copy(wallFloor = null)
        refBottom != null -> copy(refBottom = null)
        else -> copy(refTop = null)
    }

    val canBuild: Boolean get() = step == Step.CORNERS && corners.size >= 3

    /** The room, or the reason it cannot be built (a tap on the wrong side of the horizon, for example). */
    fun build(): Result<PanoRoom> = runCatching {
        val camH = PanoGeometry.cameraHeight(refHeightM, refTop!!.second, refBottom!!.second)
        val ceil = PanoGeometry.ceilingHeight(camH, wallFloor!!.second, wallCeiling!!.second)
        if (ceil !in 1.8..6.0) throw BuildError(BuildError.Kind.CEILING, ceil)
        val pts = corners.map { (u, v) ->
            if (v > 0.5f) PanoGeometry.floorPoint(camH, u, v) else PanoGeometry.pointBelowCeiling(camH, ceil, u, v)
        }
        val room = PanoRoom(pts, ceil, camH)
        if (!room.inside(0.0, 0.0)) throw BuildError(BuildError.Kind.OUTSIDE, 0.0)
        if (room.area !in 1.0..200.0) throw BuildError(BuildError.Kind.AREA, room.area)
        room
    }

    companion object {
        const val DOOR_M = 2.1

        /** Taps for the bundled sample photo (Poly Haven "En Suite", CC0), picked by hand on a 1600 x 800 copy. */
        val SAMPLE = PhotoRoomTaps(
            refTop = 900 / 1600f to 205 / 800f, refBottom = 900 / 1600f to 610 / 800f,
            wallFloor = 900 / 1600f to 610 / 800f, wallCeiling = 900 / 1600f to 135 / 800f,
            corners = listOf(150 / 1600f to 165 / 800f, 700 / 1600f to 125 / 800f, 1150 / 1600f to 175 / 800f, 1545 / 1600f to 190 / 800f),
        )

        /**
         * Poly Haven "Creepy Bathroom" (CC0): a stripped bathroom with damp, bare plaster and holes.
         * Reference is the open door's jamb, taken as 2.0 m (UNVERIFIED: the real door was not
         * measured). Corners are tapped at the ceiling line, where the walls are clear of debris.
         */
        val DAMP_BATHROOM = PhotoRoomTaps(
            refTop = 919 / 1600f to 208 / 800f, refBottom = 921 / 1600f to 542 / 800f,
            wallFloor = 797 / 1600f to 500 / 800f, wallCeiling = 796 / 1600f to 180 / 800f,
            corners = listOf(350 / 1600f to 161 / 800f, 796 / 1600f to 180 / 800f, 1169 / 1600f to 210 / 800f, 1574 / 1600f to 166 / 800f),
            refHeightM = 2.0,
        )

        /**
         * Poly Haven "Old Room" (CC0): a tall old room with cracked, stained and flaking plaster.
         * Reference is the doorway on the left, taken as 2.3 m (UNVERIFIED: old buildings have tall
         * doors and this one was not measured). Corners at the floor line.
         */
        val OLD_ROOM = PhotoRoomTaps(
            refTop = 121 / 1600f to 308 / 800f, refBottom = 121 / 1600f to 502 / 800f,
            wallFloor = 757 / 1600f to 474 / 800f, wallCeiling = 757 / 1600f to 266 / 800f,
            corners = listOf(370 / 1600f to 476 / 800f, 757 / 1600f to 474 / 800f, 1148 / 1600f to 474 / 800f, 1528 / 1600f to 493 / 800f),
            refHeightM = 2.3,
        )
    }
}

/**
 * Why taps cannot make a room. The screen turns [kind] into a translated message; [value] is the
 * implausible ceiling height (m) or floor area (m²).
 */
class BuildError(val kind: Kind, val value: Double) : IllegalArgumentException("$kind $value") {
    enum class Kind { CEILING, OUTSIDE, AREA }
}
