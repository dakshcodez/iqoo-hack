package com.gharparakh.room3d.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.inspect.PlanLayout
import com.gharparakh.room3d.GeometrySource
import com.gharparakh.room3d.ManualSize
import com.gharparakh.room3d.RoomGeometry
import com.gharparakh.room3d.RoomGeometryStore
import com.gharparakh.room3d.WallPin
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class Room3dState(
    val inspection: Inspection? = null,
    val room: FlatRoom? = null,
    /** The room's findings, oldest first; a finding's pin number is its place in this list. */
    val findings: List<Finding> = emptyList(),
    val geometry: RoomGeometry? = null,
    val loaded: Boolean = false,
) {
    val readOnly: Boolean get() = inspection?.status == InspectionStatus.SIGNED
}

class Room3dViewModel(
    private val inspectionId: String,
    private val roomId: String,
    inspections: InspectionRepository,
    findings: FindingRepository,
    private val store: RoomGeometryStore,
) : ViewModel() {
    private val geometry = MutableStateFlow<RoomGeometry?>(null)
    private val loaded = MutableStateFlow(false)

    val state: StateFlow<Room3dState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId).map { rooms -> rooms.firstOrNull { it.id == roomId } },
        findings.observeForRoom(roomId).map { list -> list.sortedBy { it.createdAt } },
        geometry,
        loaded,
    ) { inspection, room, list, g, isLoaded -> Room3dState(inspection, room, list, g, isLoaded) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Room3dState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            geometry.value = store.load(inspectionId, roomId)
            loaded.value = true
        }
    }

    fun save(g: RoomGeometry) {
        if (state.value.readOnly) return
        geometry.value = g
        viewModelScope.launch(Dispatchers.IO) { store.save(inspectionId, roomId, g) }
    }

    fun delete() {
        if (state.value.readOnly) return
        geometry.value = null
        viewModelScope.launch(Dispatchers.IO) { store.delete(inspectionId, roomId) }
    }
}

private enum class Mode { VIEW, AR, MANUAL }

/**
 * Final-round 3D room capture (preview). Shows the room's stored shape in 3D, and captures one
 * with ARCore or, where AR is not available, from typed sizes. Behind [Room3dFeature].
 */
@Composable
fun Room3dScreen(inspectionId: String, roomId: String, onBack: () -> Unit, onOpenFinding: (String) -> Unit) {
    val vm = appViewModel(key = "room3d-$roomId") {
        Room3dViewModel(inspectionId, roomId, it.inspections, it.findings, it.roomGeometry)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var mode by rememberSaveable { mutableStateOf(Mode.VIEW) }
    var arAvailability by remember { mutableStateOf<ArAvailability?>(null) }
    var notice by rememberSaveable { mutableStateOf<Int?>(null) }
    var noticeDetail by rememberSaveable { mutableStateOf<String?>(null) }
    var pinEditing by remember { mutableStateOf<Finding?>(null) }

    LaunchedEffect(Unit) { arAvailability = ArSupport.check(context) }
    BackHandler(enabled = mode != Mode.VIEW) { mode = Mode.VIEW }

    val typeNames = state.findings.associate { it.id to stringResource(it.type.labelRes()) }
    val pinStyles = state.findings.mapIndexed { i, f -> Pin3d(f.id, (i + 1).toString(), Color(PlanLayout.colorFor(f.type.name))) }

    if (mode == Mode.AR) {
        ArCaptureScreen(
            findings = pinStyles.map { PinChoice(it.findingId, "${it.label} · ${typeNames[it.findingId].orEmpty()}", it.color) },
            onSaved = { g ->
                vm.save(g)
                notice = null
                mode = Mode.VIEW
            },
            onFallback = { reason, detail ->
                notice = when (reason) {
                    ArFallback.UNSUPPORTED -> R.string.room3d_ar_unsupported
                    ArFallback.DECLINED -> R.string.room3d_ar_declined
                    ArFallback.FAILED -> R.string.room3d_ar_failed
                }
                noticeDetail = detail
                if (reason == ArFallback.UNSUPPORTED) arAvailability = ArAvailability.UNSUPPORTED
                mode = Mode.MANUAL
            },
        )
        return
    }

    AppScaffold(
        title = state.room?.name?.let { "$it · ${stringResource(R.string.room3d_title)}" } ?: stringResource(R.string.room3d_title),
        onBack = { if (mode == Mode.VIEW) onBack() else mode = Mode.VIEW },
    ) { padding ->
        when (mode) {
            Mode.MANUAL -> ManualSizeForm(
                initial = state.geometry,
                notice = notice?.let { stringResource(it, noticeDetail.orEmpty()) },
                modifier = Modifier.fillMaxSize().padding(padding),
                onSave = { g ->
                    // Pins that still fit the new walls are kept.
                    val kept = state.geometry?.pins.orEmpty().filter { p ->
                        g.walls.getOrNull(p.wall)?.let { p.along <= it.length } == true && p.height <= g.ceilingHeight
                    }
                    vm.save(g.copy(pins = kept))
                    notice = null
                    mode = Mode.VIEW
                },
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = PagePadding, end = PagePadding, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Pill(stringResource(R.string.room3d_preview), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, icon = Icons.Outlined.ViewInAr)
                }
                val g = state.geometry
                if (g == null) {
                    if (state.loaded) item { Text(stringResource(R.string.room3d_none), style = MaterialTheme.typography.bodyLarge) }
                } else {
                    item {
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            RoomView3d(g, pinStyles, Modifier.fillMaxWidth().height(340.dp), onPinTap = onOpenFinding)
                        }
                    }
                    item { Text(stringResource(R.string.room3d_view_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    item { GeometryFacts(g) }
                }
                if (state.readOnly) {
                    item { Text(stringResource(R.string.room3d_signed_readonly), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                } else {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val unsupported = arAvailability == ArAvailability.UNSUPPORTED
                            if (arAvailability == null) Text(stringResource(R.string.room3d_ar_checking), style = MaterialTheme.typography.bodyMedium)
                            if (unsupported) Text(stringResource(R.string.room3d_ar_unsupported), style = MaterialTheme.typography.bodyMedium)
                            if (arAvailability == ArAvailability.UNKNOWN) Text(stringResource(R.string.room3d_ar_unknown), style = MaterialTheme.typography.bodyMedium)
                            if (arAvailability == ArAvailability.NEEDS_INSTALL) Text(stringResource(R.string.room3d_ar_needs_install), style = MaterialTheme.typography.bodyMedium)
                            BigButton(
                                stringResource(if (g == null) R.string.room3d_capture_ar else R.string.room3d_recapture_ar),
                                { mode = Mode.AR },
                                icon = Icons.Outlined.ViewInAr,
                                enabled = arAvailability != null && !unsupported,
                            )
                            BigButton(stringResource(R.string.room3d_enter_sizes), { notice = null; mode = Mode.MANUAL }, icon = Icons.Outlined.Edit, primary = false)
                            if (g != null) BigButton(stringResource(R.string.room3d_delete), vm::delete, icon = Icons.Outlined.Delete, primary = false)
                        }
                    }
                }
                if (g != null && state.findings.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.room3d_pins_heading)) }
                    items(state.findings, key = { it.id }) { f ->
                        val style = pinStyles.first { it.findingId == f.id }
                        PinRow(
                            style = style,
                            title = typeNames[f.id].orEmpty(),
                            pin = g.pins.firstOrNull { it.findingId == f.id },
                            readOnly = state.readOnly,
                            onEdit = { pinEditing = f },
                        )
                    }
                }
            }
        }
    }

    val editing = pinEditing
    val g = state.geometry
    if (editing != null && g != null) {
        PinEditor(
            geometry = g,
            existing = g.pins.firstOrNull { it.findingId == editing.id },
            findingId = editing.id,
            onDismiss = { pinEditing = null },
            onPlace = { vm.save(g.withPin(it)); pinEditing = null },
            onRemove = { vm.save(g.withoutPin(editing.id)); pinEditing = null },
        )
    }
}

@Composable
private fun GeometryFacts(g: RoomGeometry) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            listOf(
                stringResource(R.string.room3d_area, metres(g.area)),
                stringResource(R.string.room3d_perimeter, metres(g.perimeter)),
                stringResource(R.string.room3d_height, metres(g.ceilingHeight)),
            ).joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(if (g.source == GeometrySource.AR) R.string.room3d_source_ar else R.string.room3d_source_manual),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(stringResource(R.string.room3d_estimate_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.room3d_in_report), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PinRow(style: Pin3d, title: String, pin: WallPin?, readOnly: Boolean, onEdit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).background(style.color, CircleShape), contentAlignment = Alignment.Center) {
            Text(style.label, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                if (pin == null) stringResource(R.string.room3d_unpinned)
                else stringResource(R.string.room3d_pinned_at, pin.wall + 1, metres(pin.along), metres(pin.height)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!readOnly) {
            TextButton(onEdit, Modifier.heightIn(min = 56.dp)) {
                Text(stringResource(if (pin == null) R.string.room3d_pin_finding else R.string.room3d_move_pin))
            }
        }
    }
}

/** Places a pin by wall and position, for typed rooms (and to correct an AR tap). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinEditor(
    geometry: RoomGeometry,
    existing: WallPin?,
    findingId: String,
    onDismiss: () -> Unit,
    onPlace: (WallPin) -> Unit,
    onRemove: () -> Unit,
) {
    var wall by remember { mutableIntStateOf(existing?.wall ?: 0) }
    val length = geometry.walls[wall].length
    var along by remember { mutableDoubleStateOf(existing?.along ?: (geometry.walls[0].length / 2)) }
    var height by remember { mutableDoubleStateOf(existing?.height ?: minOf(1.2, geometry.ceilingHeight)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.room3d_pin_finding)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    geometry.walls.forEach { w ->
                        FilterChip(
                            selected = w.index == wall,
                            onClick = {
                                wall = w.index
                                along = along.coerceIn(0.0, w.length)
                            },
                            label = { Text(stringResource(R.string.room3d_wall_n, w.index + 1)) },
                            modifier = Modifier.heightIn(min = 56.dp),
                        )
                    }
                }
                Text(stringResource(R.string.room3d_along, metres(along.coerceIn(0.0, length))))
                Slider(value = along.coerceIn(0.0, length).toFloat(), onValueChange = { along = it.toDouble() }, valueRange = 0f..length.toFloat())
                Text(stringResource(R.string.room3d_pin_height, metres(height)))
                Slider(value = height.toFloat(), onValueChange = { height = it.toDouble() }, valueRange = 0f..geometry.ceilingHeight.toFloat())
            }
        },
        confirmButton = {
            TextButton({ onPlace(WallPin(findingId, wall, along.coerceIn(0.0, length), height)) }, Modifier.heightIn(min = 56.dp)) {
                Text(stringResource(R.string.room3d_place_pin))
            }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(onRemove, Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.room3d_remove_pin)) }
                }
                TextButton(onDismiss, Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.room3d_cancel)) }
            }
        },
    )
}

/** The fallback: a rectangle from three tape-measured sizes. */
@Composable
private fun ManualSizeForm(initial: RoomGeometry?, notice: String?, modifier: Modifier, onSave: (RoomGeometry) -> Unit) {
    val walls = initial?.walls
    var length by remember { mutableStateOf(walls?.getOrNull(0)?.let { metres(it.length) }.orEmpty()) }
    var width by remember { mutableStateOf(walls?.getOrNull(1)?.let { metres(it.length) }.orEmpty()) }
    var height by remember { mutableStateOf(initial?.let { metres(it.ceilingHeight) }.orEmpty()) }
    val invalid = ManualSize.invalidFields(length, width, height)

    Column(modifier.padding(horizontal = PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (notice != null) Text(notice, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.room3d_manual_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.room3d_manual_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SizeField(length, { length = it }, R.string.room3d_length, R.string.room3d_side_range, length.isNotEmpty() && ManualSize.Field.LENGTH in invalid)
        SizeField(width, { width = it }, R.string.room3d_width, R.string.room3d_side_range, width.isNotEmpty() && ManualSize.Field.WIDTH in invalid)
        SizeField(height, { height = it }, R.string.room3d_ceiling_field, R.string.room3d_height_range, height.isNotEmpty() && ManualSize.Field.HEIGHT in invalid, last = true)
        BigButton(
            stringResource(R.string.room3d_save),
            { ManualSize.toGeometry(length, width, height)?.let(onSave) },
            enabled = invalid.isEmpty(),
        )
    }
}

@Composable
private fun SizeField(value: String, onChange: (String) -> Unit, label: Int, range: Int, error: Boolean, last: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        supportingText = { Text(stringResource(range)) },
        isError = error,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
}
