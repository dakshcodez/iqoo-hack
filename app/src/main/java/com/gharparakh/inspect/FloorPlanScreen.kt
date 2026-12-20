package com.gharparakh.inspect

import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingType
import com.gharparakh.data.FixtureRepository
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.GharParakhDatabase
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.PromiseRepository
import com.gharparakh.data.TileMapRepository
import com.gharparakh.report.NoticeCard
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.ConfidenceChip
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.labelRes
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

data class FloorPlanState(
    val loaded: Boolean = false,
    val rooms: List<FlatRoom> = emptyList(),
    /** Findings in report order: room by room, then by time (the PDF numbers them the same way). */
    val findings: List<Finding> = emptyList(),
    /** Findings with their media and measurements; the screen turns these into localised timeline entries. */
    val evidence: List<com.gharparakh.data.FindingWithEvidence> = emptyList(),
    val roomCompletions: List<RoomCompletionMetrics> = emptyList(),
    val signed: Boolean = false,
    /** The finding being placed, when the screen was opened to place one. */
    val placing: Finding? = null,
    /** Set when a change was refused because the inspection is signed. */
    val refused: Boolean = false,
) {
    val rects: List<PlanRect> get() = PlanLayout.rooms(rooms.size)
    val pins: List<PlanLayout.Pin>
        get() = PlanLayout.pins(rects, findings.map { f -> PlanLayout.PinInput(rooms.indexOfFirst { it.id == f.roomId }, f.planX, f.planY) })
    val overallCompletionPercent: Int
        get() = if (roomCompletions.isEmpty()) 0 else roomCompletions.sumOf { it.completionPercent } / roomCompletions.size
}

class FloorPlanViewModel(
    private val inspectionId: String,
    private val placeFindingId: String?,
    private val inspections: InspectionRepository,
    private val findings: FindingRepository,
    private val tileMaps: TileMapRepository,
    private val fixtures: FixtureRepository,
    private val promises: PromiseRepository,
    private val db: GharParakhDatabase,
) : ViewModel() {
    private val refused = MutableStateFlow(false)

    val state: StateFlow<FloorPlanState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        findings.observeForInspection(inspectionId),
        combine(
            tileMaps.observeInspectionTiles(inspectionId),
            fixtures.observeForInspection(inspectionId),
            promises.observeForInspection(inspectionId),
        ) { t, fx, pr -> Triple(t, fx, pr) },
        refused,
    ) { inspection, rooms, all, commissioning, refusedFlag ->
        val (tiles, fx, pr) = commissioning
        val ordered = rooms.flatMap { r -> all.filter { it.roomId == r.id }.sortedBy { it.createdAt } } +
            all.filter { f -> rooms.none { it.id == f.roomId } }.sortedBy { it.createdAt }

        val richFindings = withContext(Dispatchers.IO) {
            all.map { f ->
                com.gharparakh.data.FindingWithEvidence(
                    f,
                    db.media().listForFinding(f.id),
                    db.measurements().listForFinding(f.id),
                )
            }
        }
        val completions = SpatialTimelineBuilder.computeRoomCompletions(rooms, richFindings, tiles, fx, pr)

        FloorPlanState(
            loaded = true,
            rooms = rooms,
            findings = ordered,
            evidence = richFindings,
            roomCompletions = completions,
            signed = inspection?.status == InspectionStatus.SIGNED,
            placing = placeFindingId?.let { id -> all.firstOrNull { it.id == id } },
            refused = refusedFlag,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FloorPlanState())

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

    fun toggleConfirm(findingId: String, confirmed: Boolean) {
        if (state.value.signed) return
        viewModelScope.launch {
            runCatching { findings.setConfirmed(findingId, confirmed) }
                .onFailure { refused.value = true }
        }
    }
}

/**
 * SpatialPin 2.0: Interactive 3D/2D Floor Plan + Room-wise Completion Percentages + Chronological
 * Spatial Evidence Timeline (Phase 7).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloorPlanScreen(
    inspectionId: String,
    placeFindingId: String?,
    onBack: () -> Unit,
    onOpenFinding: (findingId: String) -> Unit,
    initialTab: Int = 0, // 0 = 3D Plan, 1 = 2D Plan, 2 = Timeline
) {
    val vm = appViewModel(key = "plan-$inspectionId-$placeFindingId") {
        FloorPlanViewModel(
            inspectionId, placeFindingId,
            it.inspections, it.findings, it.tileMaps, it.fixtures, it.promises, it.database,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val resources = androidx.compose.ui.platform.LocalResources.current
    val timeline = remember(state.rooms, state.evidence, resources) {
        SpatialTimelineBuilder.buildTimeline(
            state.rooms,
            state.evidence,
            text = TimelineText { id, args -> resources.getString(id, *args) },
        )
    }
    val placing = state.placing?.takeIf { !state.signed }
    val placingRoom = placing?.let { p -> state.rooms.firstOrNull { it.id == p.roomId } }
    var selectedTab by rememberSaveable { mutableIntStateOf(if (placing != null) 1 else initialTab) }
    var timelineRoomFilter by rememberSaveable { mutableStateOf<String?>(null) }

    AppScaffold(
        stringResource(R.string.title_floor_plan),
        onBack,
        bottomBar = {
            if (placing != null) BottomActionBar { BigButton(stringResource(R.string.plan_done), onBack, icon = Icons.Outlined.Check) }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.signed -> NoticeCard(Icons.Outlined.Lock, stringResource(R.string.plan_signed_notice), MaterialTheme.colorScheme.onSurfaceVariant)
                placing != null && placingRoom != null -> Text(
                    stringResource(R.string.plan_place_hint, stringResource(placing.type.labelRes()), placingRoom.name),
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> Text(
                    stringResource(
                        R.string.timeline_overall,
                        state.overallCompletionPercent,
                        pluralStringResource(R.plurals.timeline_rooms_count, state.rooms.size, state.rooms.size),
                        pluralStringResource(R.plurals.timeline_events_logged, timeline.size, timeline.size),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (state.refused) Text(stringResource(R.string.plan_refused), color = MaterialTheme.colorScheme.error)

            if (state.rooms.isEmpty()) {
                if (state.loaded) Text(stringResource(R.string.plan_no_rooms))
            } else {
                if (placing == null) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        val tabs = listOf(
                            stringResource(R.string.plan_view_3d),
                            stringResource(R.string.plan_view_2d),
                            stringResource(R.string.timeline_tab, timeline.size),
                        )
                        tabs.forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
                                modifier = Modifier.heightIn(min = 50.dp),
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }

                // Interactive Floor Plan View (3D or 2D)
                if (selectedTab == 0 && placing == null) {
                    Plan3DView(
                        model = Plan3DModel(
                            roomNames = state.rooms.map { r ->
                                val pct = state.roomCompletions.firstOrNull { it.roomId == r.id }?.completionPercent
                                if (pct != null) "${r.name} ($pct%)" else r.name
                            },
                            roomHasFindings = state.rooms.map { r -> state.findings.any { it.roomId == r.id } },
                            pins = state.pins,
                            pinColors = state.pins.map { p -> PlanLayout.colorFor(state.findings[p.number - 1].type.name) },
                            pinRooms = state.pins.map { p -> state.rooms.indexOfFirst { it.id == state.findings[p.number - 1].roomId } },
                            pinSurfaces = state.pins.map { p -> state.findings[p.number - 1].let { PinPlacement.surfaceOf(it.type.name, it.surfaceLabel) } },
                            pinSeverityColors = state.pins.map { p -> severityRing(state.findings[p.number - 1].severity) },
                        ),
                        aspect = PlanLayout.aspect(state.rooms.size),
                        onPinTap = { n -> state.findings.getOrNull(n - 1)?.let { onOpenFinding(it.id) } },
                        modifier = Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(24.dp)),
                    )
                    Text(stringResource(R.string.plan_3d_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Legend(state.findings.map { it.type }.distinct())
                } else if (selectedTab == 1 || placing != null) {
                    PlanCanvas(
                        state = state,
                        highlightRoom = placingRoom?.let { r -> state.rooms.indexOf(r) },
                        highlightFinding = placing?.id,
                        onTap = { x, y, pinIndex ->
                            if (placing != null) vm.place(x, y)
                            else if (pinIndex != null) onOpenFinding(state.findings[pinIndex].id)
                            else {
                                // Tapping inside a room filters the timeline below to that room!
                                val tappedRoomIdx = state.rects.indexOfFirst { it.contains(x, y) }
                                if (tappedRoomIdx >= 0) {
                                    val rid = state.rooms[tappedRoomIdx].id
                                    timelineRoomFilter = if (timelineRoomFilter == rid) null else rid
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().aspectRatio(PlanLayout.aspect(state.rooms.size)),
                    )
                    Legend(state.findings.map { it.type }.distinct())
                    val unplaced = state.pins.count { !it.placed }
                    if (unplaced > 0 && placing == null && !state.signed) {
                        Text(pluralStringResource(R.plurals.plan_unplaced, unplaced, unplaced), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(stringResource(R.string.plan_schematic_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Room-wise Completion Percentage Strip (Phase 7)
                if (placing == null && state.roomCompletions.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.timeline_progress_heading), trailing = stringResource(R.string.timeline_progress_total, state.overallCompletionPercent))
                    RoomCompletionSection(
                        completions = state.roomCompletions,
                        selectedRoomId = timelineRoomFilter,
                        onSelectRoom = { rid -> timelineRoomFilter = if (timelineRoomFilter == rid) null else rid },
                    )
                }

                // Spatial Evidence Timeline (always shown on Tab 2, and shown underneath the floor plan on Tabs 0 & 1!)
                if (placing == null) {
                    val visibleTimeline = timeline.filter { timelineRoomFilter == null || it.roomId == timelineRoomFilter }
                    SectionHeader(
                        stringResource(R.string.timeline_heading),
                        trailing = pluralStringResource(R.plurals.timeline_events_count, visibleTimeline.size, visibleTimeline.size),
                    )
                    if (state.rooms.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = timelineRoomFilter == null,
                                    onClick = { timelineRoomFilter = null },
                                    label = { Text(stringResource(R.string.timeline_all_rooms)) },
                                )
                            }
                            items(state.rooms, key = { it.id }) { r ->
                                FilterChip(
                                    selected = timelineRoomFilter == r.id,
                                    onClick = { timelineRoomFilter = if (timelineRoomFilter == r.id) null else r.id },
                                    label = { Text(r.name) },
                                )
                            }
                        }
                    }

                    if (visibleTimeline.isEmpty()) {
                        Text(
                            stringResource(R.string.timeline_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        visibleTimeline.forEach { entry ->
                            TimelineEventCard(
                                entry = entry,
                                signed = state.signed,
                                onClick = { onOpenFinding(entry.findingId) },
                                onToggleConfirm = { vm.toggleConfirm(entry.findingId, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomCompletionSection(
    completions: List<RoomCompletionMetrics>,
    selectedRoomId: String?,
    onSelectRoom: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        completions.forEach { m ->
            val selected = m.roomId == selectedRoomId
            Card(
                colors = CardDefaults.cardColors(containerColor = if (selected) colors.primaryContainer else colors.surfaceContainerLowest),
                border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().clickable { onSelectRoom(m.roomId) },
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${m.roomName} (${m.roomCode})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${m.completionPercent}%", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                    }
                    LinearProgressIndicator(
                        progress = { m.completionPercent / 100f },
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                    )
                    val details = buildList {
                        if (m.tagConfirmed) add(stringResource(R.string.timeline_tag_verified))
                        if (m.tilesTotal > 0) add(stringResource(R.string.timeline_tiles_progress, m.tilesScreened, m.tilesTotal))
                        if (m.fixturesTotal > 0) add(stringResource(R.string.timeline_fixtures_progress, m.fixturesTested, m.fixturesTotal))
                        if (m.promisesTotal > 0) add(stringResource(R.string.timeline_specs_progress, m.promisesVerified, m.promisesTotal))
                        add(pluralStringResource(R.plurals.timeline_findings_count, m.findingsCount, m.findingsCount))
                    }.joinToString(" · ")
                    Text(details, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun TimelineEventCard(
    entry: SpatialTimelineEntry,
    signed: Boolean,
    onClick: () -> Unit,
    onToggleConfirm: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Schedule, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                    Text(
                        "${entry.formattedTime} — ${entry.roomName}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                }
                Pill(entry.categoryLabel, colors.secondaryContainer, colors.onSecondaryContainer)
            }

            Text(entry.headline, style = MaterialTheme.typography.titleMedium)

            if (entry.detail.isNotBlank() && entry.detail != entry.headline) {
                Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 3)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (entry.photoCount > 0) {
                    Pill(pluralStringResource(R.plurals.timeline_photo_count, entry.photoCount, entry.photoCount), colors.surfaceVariant, colors.onSurfaceVariant, icon = Icons.Outlined.Image)
                }
                if (entry.audioCount > 0) {
                    Pill(pluralStringResource(R.plurals.timeline_audio_count, entry.audioCount, entry.audioCount), colors.surfaceVariant, colors.onSurfaceVariant, icon = Icons.Outlined.GraphicEq)
                }
                entry.measurementText?.let { m ->
                    Pill(m, colors.tertiaryContainer, colors.onTertiaryContainer)
                }
                entry.confidence?.let { c ->
                    ConfidenceChip(c, isDefect = true)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Pill(
                    entry.statusBadge,
                    if (entry.userConfirmed) ResultColors.Ok.copy(alpha = 0.16f) else colors.surfaceVariant,
                    if (entry.userConfirmed) ResultColors.Ok else colors.onSurfaceVariant,
                    icon = if (entry.userConfirmed) Icons.Outlined.CheckCircle else null,
                )
                if (!signed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = entry.userConfirmed, onCheckedChange = onToggleConfirm)
                        Text(stringResource(R.string.timeline_confirmed), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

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
    val resources = androidx.compose.ui.platform.LocalResources.current
    val pinRadius = with(density) { 13.dp.toPx() }
    val rects = state.rects
    val pins = state.pins
    val roomText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.onSurface.toArgb(); textSize = with(density) { 13.dp.toPx() }; typeface = Typeface.DEFAULT_BOLD
    }
    val pctText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.primary.toArgb(); textSize = with(density) { 11.dp.toPx() }; typeface = Typeface.DEFAULT_BOLD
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
            val room = state.rooms[i]
            val name = room.name
            val maxChars = ((r.w * w - 16.dp.toPx()) / (roomText.textSize * 0.55f)).toInt().coerceAtLeast(4)
            drawContext.canvas.nativeCanvas.drawText(
                if (name.length > maxChars) name.take(maxChars - 1) + "…" else name,
                tl.x + 8.dp.toPx(), tl.y + 18.dp.toPx(), roomText,
            )
            val pct = state.roomCompletions.firstOrNull { it.roomId == room.id }?.completionPercent
            if (pct != null) {
                drawContext.canvas.nativeCanvas.drawText(
                    resources.getString(R.string.plan_pct_complete, pct),
                    tl.x + 8.dp.toPx(), tl.y + 33.dp.toPx(), pctText,
                )
            }
        }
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

private fun severityRing(s: com.gharparakh.data.Severity?): Int? = when (s?.name) {
    "HIGH" -> 0xFFC62828.toInt()
    "MEDIUM" -> 0xFFF9A825.toInt()
    "LOW" -> 0xFF2E7D32.toInt()
    else -> null
}
