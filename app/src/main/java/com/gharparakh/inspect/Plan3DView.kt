package com.gharparakh.inspect

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Colours of the 3D plan: a light, warm "model on a sand table" look that matches the app's beige
 * theme. Findings keep their PlanLayout type colours, so they stand out against the neutral rooms.
 */
object Plan3DColors {
    val SkyTop = Color(0xFFFBF7F0)
    val SkyBottom = Color(0xFFEDE3D3)
    val Grid = Color(0x338C7B68)
    val Floor = Color(0xFFE6D8C3)
    val FloorFindings = Color(0xFFF1C9B4)
    val FloorHighlight = Color(0xFFBFE0DA)
    val Glass = Color(0x66FFFFFF)
    val Edge = Color(0xFF8A5A44)
    val Label = Color(0xFF3B2A20)
}

/** What the 3D plan draws: room names and whether each has findings, and the pins with their colours. */
data class Plan3DModel(
    val roomNames: List<String>,
    val roomHasFindings: List<Boolean>,
    val pins: List<PlanLayout.Pin>,
    /** ARGB colour per pin (finding type), same order as [pins]. */
    val pinColors: List<Int>,
    /** Room index of each pin, same order as [pins]. */
    val pinRooms: List<Int> = emptyList(),
    /** Surface of each pin, same order as [pins]. */
    val pinSurfaces: List<PinSurface> = emptyList(),
    /** ARGB severity ring per pin, or null when the user has not set a severity. */
    val pinSeverityColors: List<Int?> = emptyList(),
)

/**
 * The schematic plan as a small 3D "doll's house": each room box gets glass walls, each finding a
 * beam of light in its type's colour, numbered like the report. Drag to orbit, pinch to zoom,
 * double-tap to reset, tap a beam to open its finding. Turns slowly on its own until touched.
 * Drawn with Compose Canvas and a painter's sort: no 3D engine, works offline on any phone.
 */
@Composable
fun Plan3DView(
    model: Plan3DModel,
    aspect: Float,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    highlightRoom: Int? = null,
    onPinTap: (pinNumber: Int) -> Unit = {},
) {
    // Saveable, so turning the phone or switching 2D and back keeps the view.
    var yaw by rememberSaveable { mutableFloatStateOf(PlanProjection.DEFAULT_YAW) }
    var pitch by rememberSaveable { mutableFloatStateOf(PlanProjection.DEFAULT_PITCH) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var touched by rememberSaveable { mutableStateOf(false) }
    // Slow idle turn, about 40 s a revolution, until the first touch.
    LaunchedEffect(touched) {
        if (touched) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { t ->
                if (last != 0L) yaw += (t - last) / 1e9f * 0.16f
                last = t
            }
        }
    }
    val pulse by rememberInfiniteTransition(label = "beams").animateFloat(
        0.55f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse), label = "pulse",
    )
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3B2A20.toInt(); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            setShadowLayer(8f, 0f, 0f, 0xFFFFFFFF.toInt())
        }
    }
    val pinPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER } }
    var lastProjection by remember { mutableStateOf<PlanProjection?>(null) }

    val gestures = if (!interactive) Modifier else Modifier
        .pointerInput(Unit) {
            // One finger turns the view only on a mostly sideways drag; an up-down drag is left to
            // the page scroll, so the legend under the plan stays reachable one-handed. Two fingers
            // tilt (drag up or down), turn and pinch-zoom.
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
                        touched = true
                        val pan = event.calculatePan()
                        yaw -= pan.x / size.width * 3.2f
                        pitch = (pitch + pan.y / size.height * 2.2f).coerceIn(PlanProjection.MIN_PITCH, PlanProjection.MAX_PITCH)
                        zoom = (zoom * event.calculateZoom()).coerceIn(PlanProjection.MIN_ZOOM, PlanProjection.MAX_ZOOM)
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
                        true -> { touched = true; yaw -= d.x / size.width * 3.2f; c.consume() }
                        false -> break
                        null -> Unit
                    }
                }
            }
        }
        .pointerInput(model) {
            detectTapGestures(
                onDoubleTap = {
                    touched = true
                    yaw = PlanProjection.DEFAULT_YAW; pitch = PlanProjection.DEFAULT_PITCH; zoom = 1f
                },
                onTap = { o ->
                    val proj = lastProjection ?: return@detectTapGestures
                    val radius = 26.dp.toPx()
                    val rects = PlanLayout.rooms(model.roomNames.size)
                    model.pins.mapIndexed { i, p ->
                        val a = model.anchorOf(i, rects)
                        p to proj.plan(a.x, a.y, a.height + BEAM_RISE)
                    }
                        .map { (p, s) -> p to hypot(s.x - o.x, s.y - o.y) }
                        .filter { it.second <= radius }
                        .minByOrNull { it.second }
                        ?.let { (p, _) -> touched = true; onPinTap(p.number) }
                },
            )
        }

    Canvas(modifier.then(gestures)) {
        val proj = PlanProjection(aspect, yaw, pitch, zoom, size.width, size.height)
        lastProjection = proj
        drawRect(Brush.verticalGradient(listOf(Plan3DColors.SkyTop, Plan3DColors.SkyBottom)))
        drawGrid(proj)

        val rects = PlanLayout.rooms(model.roomNames.size)
        // Floors first: they are all at y = 0, under everything else.
        rects.forEachIndexed { i, r ->
            val inset = 0.012f
            val color = when {
                i == highlightRoom -> Plan3DColors.FloorHighlight
                model.roomHasFindings.getOrElse(i) { false } -> Plan3DColors.FloorFindings
                else -> Plan3DColors.Floor
            }
            drawPoly(listOf(
                proj.plan(r.x + inset, r.y + inset), proj.plan(r.right - inset, r.y + inset),
                proj.plan(r.right - inset, r.bottom - inset), proj.plan(r.x + inset, r.bottom - inset),
            ), color)
        }

        // Walls far to near, then every beam on top, far to near. A wall pin sits on its wall's
        // plane, so sorting pins among the walls made it flip in front of and behind its own glass.
        val items = mutableListOf<Pair<Float, DrawScope.() -> Unit>>()
        val beams = mutableListOf<Pair<Float, DrawScope.() -> Unit>>()
        rects.forEach { r ->
            val inset = 0.012f
            val corners = listOf(
                r.x + inset to r.y + inset, r.right - inset to r.y + inset,
                r.right - inset to r.bottom - inset, r.x + inset to r.bottom - inset,
            )
            for (k in 0 until 4) {
                val (ax, ay) = corners[k]
                val (bx, by) = corners[(k + 1) % 4]
                val quad = listOf(proj.plan(ax, ay), proj.plan(bx, by), proj.plan(bx, by, WALL_HEIGHT), proj.plan(ax, ay, WALL_HEIGHT))
                val depth = quad.map { it.depth }.average().toFloat()
                items += depth to {
                    drawPoly(quad, Plan3DColors.Glass)
                    drawLine(Plan3DColors.Edge.copy(alpha = 0.85f), quad[2].o(), quad[3].o(), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Plan3DColors.Edge.copy(alpha = 0.35f), quad[0].o(), quad[3].o(), strokeWidth = 1.2f)
                }
            }
        }
        model.pins.forEachIndexed { i, p ->
            val a = model.anchorOf(i, rects)
            val base = proj.plan(a.x, a.y, a.height)
            val top = proj.plan(a.x, a.y, a.height + BEAM_RISE)
            val ring = model.pinSeverityColors.getOrNull(i)?.let { Color(it) }
            val c = Color(model.pinColors.getOrElse(i) { 0xFF5CE1E6.toInt() })
            beams += base.depth to {
                val u = 1.dp.toPx()
                drawCircle(c.copy(alpha = 0.35f * pulse), 7f * u * pulse, base.o(), style = Stroke(1.2f * u))
                drawLine(
                    Brush.verticalGradient(listOf(c, c.copy(alpha = 0.05f)), startY = top.y, endY = base.y),
                    base.o(), top.o(), strokeWidth = 3f * u, cap = StrokeCap.Round,
                )
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.55f * pulse), Color.Transparent), top.o(), 18f * u), 18f * u, top.o())
                val r = (if (p.placed) 9f else 8f) * u
                drawCircle(c, r, top.o())
                if (!p.placed) drawCircle(Color.White.copy(alpha = 0.8f), r, top.o(), style = Stroke(1.3f * u))
                if (ring != null) drawCircle(ring, r + 2.6f * u, top.o(), style = Stroke(2.2f * u))
                pinPaint.color = android.graphics.Color.WHITE
                pinPaint.textSize = 10f * u
                drawContext.canvas.nativeCanvas.drawText(p.number.toString(), top.x, top.y + 3.5f * u, pinPaint)
            }
        }
        items.sortedByDescending { it.first }.forEach { it.second(this) }
        beams.sortedByDescending { it.first }.forEach { it.second(this) }

        // Room names float above each room, always on top.
        labelPaint.textSize = 13.dp.toPx()
        rects.forEachIndexed { i, r ->
            val s = proj.plan(r.x + r.w / 2f, r.y + r.h / 2f, WALL_HEIGHT + 0.05f)
            drawContext.canvas.nativeCanvas.drawText(model.roomNames[i], s.x, s.y, labelPaint)
        }
    }
}

private const val WALL_HEIGHT = PinPlacement.WALL_HEIGHT

/**
 * Where pin [i] stands. Only a pin the user placed goes on its wall or ceiling: an unplaced pin's
 * spot is made up (the room's default), so it stays on the floor there rather than claim a wall
 * nobody chose.
 */
private fun Plan3DModel.anchorOf(i: Int, rects: List<PlanRect>): PinPlacement.Anchor {
    val p = pins[i]
    val room = rects.getOrNull(pinRooms.getOrElse(i) { -1 })
    return if (room == null || !p.placed) PinPlacement.Anchor(p.x, p.y, 0f)
    else PinPlacement.anchor(room, p.x, p.y, pinSurfaces.getOrElse(i) { PinSurface.FLOOR })
}
/** How far a pin's light rises above the point it marks. */
private const val BEAM_RISE = 0.14f

private fun PlanProjection.P.o() = Offset(x, y)

private fun DrawScope.drawPoly(points: List<PlanProjection.P>, color: Color) {
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        close()
    }
    drawPath(path, color)
}

/** A faint grid on the ground around the flat, for depth. */
private fun DrawScope.drawGrid(proj: PlanProjection) {
    val n = 12
    val lo = -0.6f
    val hi = 1.6f
    for (k in 0..n) {
        val t = lo + (hi - lo) * k / n
        drawLine(Plan3DColors.Grid, proj.plan(t, lo).o(), proj.plan(t, hi).o(), strokeWidth = 1.2f)
        drawLine(Plan3DColors.Grid, proj.plan(lo, t).o(), proj.plan(hi, t).o(), strokeWidth = 1.2f)
    }
}
