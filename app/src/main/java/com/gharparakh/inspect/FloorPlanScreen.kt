package com.gharparakh.inspect

import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingType
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.report.NoticeCard
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.labelRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.hypot

data class FloorPlanState(
    val loaded: Boolean = false,
    val rooms: List<FlatRoom> = emptyList(),
    /** Findings in report order: room by room, then by time (the PDF numbers them the same way). */
    val findings: List<Finding> = emptyList(),
    val signed: Boolean = false,
    /** The finding being placed, when the screen was opened to place one. */
    val placing: Finding? = null,
    /** Set when a change was refused because the inspection is signed. */
    val refused: Boolean = false,
) {
    val rects: List<PlanRect> get() = PlanLayout.rooms(rooms.size)
    val pins: List<PlanLayout.Pin>
        get() = PlanLayout.pins(rects, findings.map { f -> PlanLayout.PinInput(rooms.indexOfFirst { it.id == f.roomId }, f.planX, f.planY) })
}

class FloorPlanViewModel(
    inspectionId: String,
    private val placeFindingId: String?,
    inspections: InspectionRepository,
    private val findings: FindingRepository,
) : ViewModel() {
    private val refused = MutableStateFlow(false)

    val state: StateFlow<FloorPlanState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        findings.observeForInspection(inspectionId),
        refused,
    ) { inspection, rooms, all, refused ->
        val ordered = rooms.flatMap { r -> all.filter { it.roomId == r.id }.sortedBy { it.createdAt } } +
            all.filter { f -> rooms.none { it.id == f.roomId } }.sortedBy { it.createdAt }
        FloorPlanState(
            loaded = true,
            rooms = rooms,
            findings = ordered,
            signed = inspection?.status == InspectionStatus.SIGNED,
            placing = placeFindingId?.let { id -> all.firstOrNull { it.id == id } },
            refused = refused,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FloorPlanState())

    /**
     * Moves the pin being placed to a plan point in the finding's own room. A tap in another room
     * is ignored (the room is highlighted); one near the room's edge is pulled slightly inside.
     */
    fun place(x: Float, y: Float) {
        val s = state.value
        val f = s.placing ?: return
        val rect = s.rects.getOrNull(s.rooms.indexOfFirst { it.id == f.roomId }) ?: return
        if (!rect.contains(x, y)) return
        val (px, py) = rect.clamp(x, y)
        viewModelScope.launch {
            try {
                findings.setPlan(f.id, px, py)
            } catch (e: IllegalStateException) {
                Log.w(LOG_TAG, "plan pin refused: ${e.message}")
                refused.value = true
            }
        }
    }
}

/**
 * The schematic floor plan with a numbered pin per finding (SpatialPin). Opened from the room hub
 * to see where findings are, tapping a pin opens it; opened from a finding with [placeFindingId]
 * to place that finding's pin with a tap inside its room. Filled pins were placed by the user,
 * hollow ones only show the room.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloorPlanScreen(
    inspectionId: String,
    placeFindingId: String?,
    onBack: () -> Unit,
    onOpenFinding: (findingId: String) -> Unit,
) {
    val vm = appViewModel(key = "plan-$inspectionId-$placeFindingId") { FloorPlanViewModel(inspectionId, placeFindingId, it.inspections, it.findings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val placing = state.placing?.takeIf { !state.signed }
    val placingRoom = placing?.let { p -> state.rooms.firstOrNull { it.id == p.roomId } }

    AppScaffold(
        stringResource(R.string.title_floor_plan),
        onBack,
        bottomBar = {
            if (placing != null) BottomActionBar { BigButton(stringResource(R.string.plan_done), onBack, icon = Icons.Outlined.Check) }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.signed -> NoticeCard(Icons.Outlined.Lock, stringResource(R.string.plan_signed_notice), MaterialTheme.colorScheme.onSurfaceVariant)
                placing != null && placingRoom != null -> Text(
                    stringResource(R.string.plan_place_hint, stringResource(placing.type.labelRes()), placingRoom.name),
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> Text(stringResource(R.string.plan_open_hint), style = MaterialTheme.typography.bodyLarge)
            }
            if (state.refused) Text(stringResource(R.string.plan_refused), color = MaterialTheme.colorScheme.error)

            if (state.rooms.isEmpty()) {
                if (state.loaded) Text(stringResource(R.string.plan_no_rooms))
            } else {
                // Placing a pin needs the exact top-down plan; otherwise the 3D view is the default.
                var show3d by rememberSaveable { mutableStateOf(true) }
                if (placing == null) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(selected = show3d, onClick = { show3d = true }, shape = SegmentedButtonDefaults.itemShape(0, 2), modifier = Modifier.heightIn(min = 56.dp)) {
                            Text(stringResource(R.string.plan_view_3d))
                        }
                        SegmentedButton(selected = !show3d, onClick = { show3d = false }, shape = SegmentedButtonDefaults.itemShape(1, 2), modifier = Modifier.heightIn(min = 56.dp)) {
                            Text(stringResource(R.string.plan_view_2d))
                        }
                    }
                }
                if (show3d && placing == null) {
                    Plan3DView(
                        model = Plan3DModel(
                            roomNames = state.rooms.map { it.name },
                            roomHasFindings = state.rooms.map { r -> state.findings.any { it.roomId == r.id } },
                            pins = state.pins,
                            pinColors = state.pins.map { p -> PlanLayout.colorFor(state.findings[p.number - 1].type.name) },
                            pinRooms = state.pins.map { p -> state.rooms.indexOfFirst { it.id == state.findings[p.number - 1].roomId } },
                            pinSurfaces = state.pins.map { p -> state.findings[p.number - 1].let { PinPlacement.surfaceOf(it.type.name, it.surfaceLabel) } },
                            pinSeverityColors = state.pins.map { p -> severityRing(state.findings[p.number - 1].severity) },
                        ),
                        aspect = PlanLayout.aspect(state.rooms.size),
                        onPinTap = { n -> state.findings.getOrNull(n - 1)?.let { onOpenFinding(it.id) } },
                        modifier = Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(24.dp)),
                    )
                    Text(stringResource(R.string.plan_3d_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else PlanCanvas(
                    state = state,
                    highlightRoom = placingRoom?.let { r -> state.rooms.indexOf(r) },
                    highlightFinding = placing?.id,
                    onTap = { x, y, pinIndex ->
                        if (placing != null) vm.place(x, y)
                        else pinIndex?.let { onOpenFinding(state.findings[it].id) }
                    },
                    modifier = Modifier.fillMaxWidth().aspectRatio(PlanLayout.aspect(state.rooms.size)),
                )
                Legend(state.findings.map { it.type }.distinct())
                val unplaced = state.pins.count { !it.placed }
                if (unplaced > 0 && placing == null && !state.signed) {
                    Text(pluralStringResource(R.plurals.plan_unplaced, unplaced, unplaced), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(R.string.plan_schematic_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Draws rooms and pins. [onTap] gets the plan point and the index (into state.findings) of the
 * finding whose pin is under the finger, if any.
 */
@Composable
private fun PlanCanvas(
    state: FloorPlanState,
    highlightRoom: Int?,
    highlightFinding: String?,
    onTap: (x: Float, y: Float, pinIndex: Int?) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val pinRadius = with(density) { 13.dp.toPx() }
    val rects = state.rects
    val pins = state.pins
    val roomText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.onSurface.toArgb(); textSize = with(density) { 13.dp.toPx() }; typeface = Typeface.DEFAULT_BOLD
    }
    val pinText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = with(density) { 12.dp.toPx() }; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    Canvas(
        modifier
            .background(colors.surfaceContainerLowest)
            .pointerInput(pins, highlightFinding) {
                detectTapGestures { o ->
                    val x = o.x / size.width
                    val y = o.y / size.height
                    // A pin's number is its finding's position in state.findings, plus one.
                    val hit = pins
                        .map { p -> p.number - 1 to hypot(p.x * size.width - o.x, p.y * size.height - o.y) }
                        .filter { it.second <= pinRadius * 1.6f }
                        .minByOrNull { it.second }?.first
                    onTap(x, y, hit)
                }
            },
    ) {
        val w = size.width
        val h = size.height
        rects.forEachIndexed { i, r ->
            val tl = Offset(r.x * w, r.y * h)
            val sz = androidx.compose.ui.geometry.Size(r.w * w, r.h * h)
            if (i == highlightRoom) drawRect(colors.primaryContainer, tl, sz)
            drawRect(colors.outline, tl, sz, style = Stroke(width = 2.dp.toPx()))
            val name = state.rooms[i].name
            val maxChars = ((r.w * w - 16.dp.toPx()) / (roomText.textSize * 0.55f)).toInt().coerceAtLeast(4)
            drawContext.canvas.nativeCanvas.drawText(
                if (name.length > maxChars) name.take(maxChars - 1) + "…" else name,
                tl.x + 8.dp.toPx(), tl.y + 18.dp.toPx(), roomText,
            )
        }
        // Hollow pins first, so a pin the user placed is never hidden under one.
        pins.sortedBy { it.placed }.forEach { p ->
            val f = state.findings[p.number - 1]
            val c = Color(PlanLayout.colorFor(f.type.name))
            val centre = Offset(p.x * w, p.y * h)
            val selected = f.id == highlightFinding
            if (selected) drawCircle(colors.primary, pinRadius * 1.45f, centre, style = Stroke(width = 3.dp.toPx()))
            if (p.placed) {
                drawCircle(c, pinRadius, centre)
                pinText.color = android.graphics.Color.WHITE
            } else {
                drawCircle(colors.surfaceContainerLowest, pinRadius, centre)
                drawCircle(c, pinRadius, centre, style = Stroke(width = 2.5.dp.toPx()))
                pinText.color = c.toArgb()
            }
            drawContext.canvas.nativeCanvas.drawText(p.number.toString(), centre.x, centre.y + pinText.textSize * 0.36f, pinText)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(types: List<FindingType>) {
    if (types.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in types) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(12.dp).background(Color(PlanLayout.colorFor(t.name)), CircleShape))
                Text(stringResource(t.labelRes()), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Severity ring colour on a 3D pin (ARGB), or null when not set. Same hues as the review summary. */
private fun severityRing(s: com.gharparakh.data.Severity?): Int? = when (s?.name) {
    "HIGH" -> 0xFFC62828.toInt()
    "MEDIUM" -> 0xFFF9A825.toInt()
    "LOW" -> 0xFF2E7D32.toInt()
    else -> null
}
