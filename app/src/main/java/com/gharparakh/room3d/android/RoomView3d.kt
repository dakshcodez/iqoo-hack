package com.gharparakh.room3d.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gharparakh.room3d.OrbitCamera
import com.gharparakh.room3d.RoomGeometry
import com.gharparakh.room3d.ScreenPoint
import com.gharparakh.room3d.Vec3
import kotlin.math.abs

/** A finding pin to draw: [label] is its number, [color] its type colour. */
data class Pin3d(val findingId: String, val label: String, val color: Color)

/**
 * The room as a box: floor outline, walls extruded to the ceiling, findings as numbered pins on
 * their walls. Drawn on a Compose Canvas with [OrbitCamera]'s projection, so it needs no 3D engine
 * and behaves the same on any phone. Drag to orbit, pinch to zoom, tap a pin to open it.
 *
 * Walls are drawn far to near (painter's order). With convex rooms that is exact; with an L-shaped
 * room two walls can overlap wrongly at some angles, which is acceptable for a preview.
 */
@Composable
fun RoomView3d(
    geometry: RoomGeometry,
    pins: List<Pin3d>,
    modifier: Modifier = Modifier,
    onPinTap: (findingId: String) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val wallFill = colors.primary.copy(alpha = 0.10f)
    val wallEdge = colors.primary.copy(alpha = 0.75f)
    val floorFill = colors.onSurface.copy(alpha = 0.08f)
    val textMeasurer = rememberTextMeasurer()
    val span = maxOf(geometry.corners.maxOf { it.x } - geometry.corners.minOf { it.x }, geometry.corners.maxOf { it.y } - geometry.corners.minOf { it.y }, geometry.ceilingHeight)
    var camera by remember(geometry.corners, geometry.ceilingHeight) { mutableStateOf(OrbitCamera.framing(geometry)) }
    // Pin centres from the last draw, for tap hit-testing. Not state: drawing must not recompose.
    val pinScreens = remember { HashMap<String, Offset>() }

    Canvas(
        modifier
            .pointerInput(geometry) {
                // As in the 3D plan: one finger turns the room only on a sideways drag, so an
                // up-down drag still scrolls the page; two fingers turn, tilt and zoom.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var acc = Offset.Zero
                    var mine: Boolean? = null
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            mine = true
                            val pan = event.calculatePan()
                            camera = camera
                                .orbit(dYaw = -pan.x * 0.008, dPitch = pan.y * 0.006)
                                .zoom(event.calculateZoom().toDouble(), minDistance = span * 0.6, maxDistance = span * 6)
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val c = pressed.first()
                        val d = c.positionChange()
                        if (mine == null) {
                            acc += d
                            if (acc.getDistance() > viewConfiguration.touchSlop) mine = abs(acc.x) > abs(acc.y)
                        }
                        when (mine) {
                            true -> { camera = camera.orbit(dYaw = -d.x * 0.008, dPitch = 0.0); c.consume() }
                            false -> break
                            null -> Unit
                        }
                    }
                }
            }
            .pointerInput(pins) {
                detectTapGestures { tap ->
                    val radius = 28.dp.toPx()
                    pinScreens.entries
                        .minByOrNull { (it.value - tap).getDistance() }
                        ?.takeIf { (it.value - tap).getDistance() <= radius }
                        ?.let { onPinTap(it.key) }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        fun p(v: Vec3): ScreenPoint? = camera.project(v, w, h)

        val corners = geometry.corners
        val top = geometry.ceilingHeight
        val floor = corners.map { p(Vec3(it.x, it.y, 0.0)) }

        // Floor.
        if (floor.all { it != null }) {
            val path = Path().apply {
                floor.forEachIndexed { i, s -> if (i == 0) moveTo(s!!.x, s.y) else lineTo(s!!.x, s.y) }
                close()
            }
            drawPath(path, floorFill)
            drawPath(path, wallEdge, style = Stroke(width = 2.dp.toPx()))
        }

        // Walls, far to near.
        val walls = geometry.walls.mapNotNull { wall ->
            val quad = listOf(
                Vec3(wall.start.x, wall.start.y, 0.0),
                Vec3(wall.end.x, wall.end.y, 0.0),
                Vec3(wall.end.x, wall.end.y, top),
                Vec3(wall.start.x, wall.start.y, top),
            ).map { p(it) ?: return@mapNotNull null }
            quad to quad.sumOf { it.depth } / 4
        }.sortedByDescending { it.second }
        for ((quad, _) in walls) {
            val path = Path().apply {
                moveTo(quad[0].x, quad[0].y)
                quad.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            drawPath(path, wallFill)
            drawPath(path, wallEdge, style = Stroke(width = 1.5.dp.toPx()))
        }

        // Pins, far to near, each a stalk from the wall's foot and a numbered head.
        val byId = pins.associateBy { it.findingId }
        val placed = geometry.pins.mapNotNull { pin ->
            val style = byId[pin.findingId] ?: return@mapNotNull null
            val pos = geometry.pinPosition(pin) ?: return@mapNotNull null
            val head = p(pos) ?: return@mapNotNull null
            val foot = p(Vec3(pos.x, pos.y, 0.0))
            Triple(style, head, foot)
        }.sortedByDescending { it.second.depth }
        val headRadius = 12.dp.toPx()
        pinScreens.clear()
        for ((style, head, foot) in placed) {
            val c = Offset(head.x, head.y)
            if (foot != null) drawLine(style.color.copy(alpha = 0.5f), Offset(foot.x, foot.y), c, strokeWidth = 1.5.dp.toPx())
            drawCircle(Color.White, headRadius + 2.dp.toPx(), c)
            drawCircle(style.color, headRadius, c)
            val text = textMeasurer.measure(style.label, TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold))
            drawText(text, topLeft = Offset(c.x - text.size.width / 2f, c.y - text.size.height / 2f))
            pinScreens[style.findingId] = c
        }
    }
}
