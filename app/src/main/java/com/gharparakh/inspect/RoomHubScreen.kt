package com.gharparakh.inspect

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Panorama
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import com.gharparakh.data.TagSource
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.ActionTile
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.DeleteInspectionDialog
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.RoomCard
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.theme.GharParakhTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RoomHubState(
    val inspection: Inspection? = null,
    val rooms: List<FlatRoom> = emptyList(),
    val currentRoom: FlatRoom? = null,
    val findingsByRoom: Map<String, List<Finding>> = emptyMap(),
) {
    val currentFindings: List<Finding> get() = currentRoom?.let { findingsByRoom[it.id] }.orEmpty()
    val totalFindings: Int get() = findingsByRoom.values.sumOf { it.size }
}

class RoomHubViewModel(
    private val inspectionId: String,
    private val inspections: InspectionRepository,
    findings: FindingRepository,
) : ViewModel() {
    private val selectedRoomId = MutableStateFlow<String?>(null)

    val state: StateFlow<RoomHubState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        findings.observeForInspection(inspectionId),
        selectedRoomId,
    ) { inspection, rooms, all, selectedId ->
        RoomHubState(
            inspection = inspection,
            rooms = rooms,
            currentRoom = rooms.firstOrNull { it.id == selectedId } ?: rooms.firstOrNull(),
            findingsByRoom = all.sortedByDescending { it.createdAt }.groupBy { it.roomId },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RoomHubState())

    fun selectRoom(roomId: String) {
        selectedRoomId.value = roomId
    }

    fun delete(onDeleted: () -> Unit, onFailed: () -> Unit) {
        viewModelScope.launch {
            try {
                inspections.delete(inspectionId)
                onDeleted()
            } catch (e: Exception) {
                Log.e(LOG_TAG, "inspection delete failed", e)
                onFailed()
            }
        }
    }
}

@Composable
fun RoomHubScreen(
    inspectionId: String,
    /** A room picked on the room tag screen (QR or list), to select here once. */
    chosenRoomId: String?,
    onChosenRoomHandled: () -> Unit,
    onBack: () -> Unit,
    onScanRoomTag: () -> Unit,
    onTap: (roomId: String) -> Unit,
    onVision: (roomId: String) -> Unit,
    onMeasure: (roomId: String) -> Unit,
    onVoice: (roomId: String) -> Unit,
    onLiveScan: (roomId: String) -> Unit,
    onPhotoRoom: (roomId: String) -> Unit,
    /** PromiseCheck covers the whole flat: the builder's specification against what was delivered. */
    onPromiseCheck: () -> Unit = {},
    onFixtureCheck: (roomId: String) -> Unit = {},
    onOpenFinding: (findingId: String) -> Unit,
    onFloorPlan: () -> Unit,
    onFinish: () -> Unit,
    /** Final-round 3D capture; null hides the entry (the feature flag is off). */
    onRoom3d: ((roomId: String) -> Unit)? = null,
    /** Called once the inspection is deleted, to leave this screen. */
    onDeleted: () -> Unit = onBack,
) {
    val vm = appViewModel(key = inspectionId) { RoomHubViewModel(inspectionId, it.inspections, it.findings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val room = state.currentRoom
    val colors = MaterialTheme.colorScheme
    // Keep the selected room's card in view, for example after a QR scan picks a room off-screen.
    val roomRowState = rememberLazyListState()
    val context = LocalContext.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(room?.id, state.rooms.size) {
        val index = state.rooms.indexOfFirst { it.id == room?.id }
        if (index >= 0) roomRowState.animateScrollToItem(index)
    }
    LaunchedEffect(chosenRoomId) {
        chosenRoomId?.let {
            vm.selectRoom(it)
            onChosenRoomHandled()
        }
    }

    AppScaffold(
        title = state.inspection?.flatLabel.orEmpty(),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(stringResource(R.string.hub_finish), onFinish, icon = Icons.Filled.Draw)
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                InspectionSummary(state, Modifier.padding(horizontal = PagePadding))
            }

            item { SectionHeader(stringResource(R.string.hub_rooms_heading), Modifier.padding(horizontal = PagePadding)) }
            item {
                LazyRow(
                    state = roomRowState,
                    contentPadding = PaddingValues(horizontal = PagePadding),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.rooms, key = { it.id }) { r ->
                        RoomCard(
                            name = r.name,
                            code = r.code,
                            findingCount = state.findingsByRoom[r.id]?.size ?: 0,
                            selected = r.id == room?.id,
                            taggedWithQr = r.tagSource == TagSource.QR,
                            onClick = { vm.selectRoom(r.id) },
                        )
                    }
                }
            }
            item {
                ListRowCard(
                    stringResource(R.string.hub_scan_room_tag),
                    stringResource(R.string.hub_scan_room_tag_desc),
                    Icons.Outlined.QrCodeScanner,
                    colors.onSurfaceVariant,
                    colors.surfaceVariant,
                    onScanRoomTag,
                    Modifier.padding(horizontal = PagePadding),
                )
            }
            item {
                ListRowCard(
                    stringResource(R.string.hub_floor_plan),
                    stringResource(R.string.hub_floor_plan_desc),
                    Icons.Outlined.Map,
                    colors.onSurfaceVariant,
                    colors.surfaceVariant,
                    onFloorPlan,
                    Modifier.padding(horizontal = PagePadding),
                )
            }

            item { SectionHeader(stringResource(R.string.hub_handover_heading), Modifier.padding(horizontal = PagePadding)) }
            item {
                ListRowCard(
                    stringResource(R.string.hub_promisecheck),
                    stringResource(R.string.hub_promisecheck_desc),
                    Icons.AutoMirrored.Outlined.FactCheck,
                    colors.onPrimaryContainer,
                    colors.primaryContainer,
                    onPromiseCheck,
                    Modifier.padding(horizontal = PagePadding),
                )
            }
            if (room != null) {
                item {
                    ListRowCard(
                        stringResource(R.string.hub_fixturecheck),
                        stringResource(R.string.hub_fixturecheck_desc, room.name),
                        Icons.Outlined.ElectricalServices,
                        colors.onSecondaryContainer,
                        colors.secondaryContainer,
                        { onFixtureCheck(room.id) },
                        Modifier.padding(horizontal = PagePadding),
                    )
                }
            }

            if (room != null) {
                item { SectionHeader(stringResource(R.string.hub_tools), Modifier.padding(horizontal = PagePadding), trailing = room.name) }
                item {
                    Row(Modifier.padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ActionTile(
                            stringResource(R.string.tool_tap), stringResource(R.string.tool_tap_desc), Icons.Outlined.GraphicEq,
                            colors.onSecondaryContainer, colors.secondaryContainer, { onTap(room.id) }, Modifier.weight(1f),
                        )
                        ActionTile(
                            stringResource(R.string.tool_vision), stringResource(R.string.tool_vision_desc), Icons.Outlined.CameraAlt,
                            colors.onPrimaryContainer, colors.primaryContainer, { onVision(room.id) }, Modifier.weight(1f),
                        )
                    }
                }
                item {
                    Row(Modifier.padding(horizontal = PagePadding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ActionTile(
                            stringResource(R.string.tool_measure), stringResource(R.string.tool_measure_desc), Icons.Outlined.Straighten,
                            colors.onTertiaryContainer, colors.tertiaryContainer, { onMeasure(room.id) }, Modifier.weight(1f),
                        )
                        ActionTile(
                            stringResource(R.string.tool_voice), stringResource(R.string.tool_voice_desc), Icons.Outlined.Mic,
                            colors.onSurfaceVariant, colors.surfaceVariant, { onVoice(room.id) }, Modifier.weight(1f),
                        )
                    }
                }
                item { LiveScanTile({ onLiveScan(room.id) }, Modifier.padding(horizontal = PagePadding)) }
                if (onRoom3d != null) {
                    item {
                        ListRowCard(
                            stringResource(R.string.hub_room3d),
                            stringResource(R.string.hub_room3d_desc),
                            Icons.Outlined.ViewInAr,
                            colors.onTertiaryContainer,
                            colors.tertiaryContainer,
                            { onRoom3d(room.id) },
                            Modifier.padding(horizontal = PagePadding),
                            trailing = { Pill(stringResource(R.string.room3d_preview), colors.tertiaryContainer, colors.onTertiaryContainer) },
                        )
                    }
                }
                item {
                    ListRowCard(
                        stringResource(R.string.photo_room_open),
                        stringResource(R.string.photo_room_open_desc),
                        Icons.Outlined.Panorama,
                        colors.onSurfaceVariant,
                        colors.surfaceVariant,
                        { onPhotoRoom(room.id) },
                        Modifier.padding(horizontal = PagePadding),
                    )
                }
            }

            item {
                SectionHeader(
                    stringResource(R.string.hub_findings),
                    Modifier.padding(horizontal = PagePadding),
                    trailing = pluralStringResource(R.plurals.findings_count, state.currentFindings.size, state.currentFindings.size),
                )
            }
            if (state.currentFindings.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.hub_findings_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = PagePadding),
                    )
                }
            }
            items(state.currentFindings, key = { it.id }) { finding ->
                FindingRow(finding, onClick = { onOpenFinding(finding.id) }, Modifier.padding(horizontal = PagePadding))
            }

            if (state.inspection != null) {
                item { Spacer(Modifier.size(12.dp)) }
                item {
                    ListRowCard(
                        stringResource(R.string.inspection_delete),
                        stringResource(R.string.inspection_delete_desc),
                        Icons.Outlined.Delete,
                        colors.error,
                        colors.errorContainer,
                        { confirmDelete = true },
                        Modifier.padding(horizontal = PagePadding),
                    )
                }
            }
        }
    }

    val inspection = state.inspection
    if (confirmDelete && inspection != null) {
        DeleteInspectionDialog(
            flatLabel = inspection.flatLabel,
            signed = inspection.status == InspectionStatus.SIGNED,
            onConfirm = {
                confirmDelete = false
                vm.delete(onDeleted) {
                    Toast.makeText(context, R.string.inspection_delete_failed, Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun InspectionSummary(state: RoomHubState, modifier: Modifier) {
    val brand = GharParakhTheme.brand
    val inspection = state.inspection ?: return
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(brand.hero)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val signed = inspection.status == InspectionStatus.SIGNED
            Pill(
                stringResource(if (signed) R.string.status_signed else R.string.status_draft),
                Color.White.copy(alpha = 0.18f),
                brand.onHero,
            )
            Pill(
                if (inspection.language == "hi") stringResource(R.string.language_hi) else stringResource(R.string.language_en),
                Color.White.copy(alpha = 0.18f),
                brand.onHero,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Stat(state.rooms.size.toString(), stringResource(R.string.hub_rooms_heading))
            Stat(state.totalFindings.toString(), stringResource(R.string.stat_findings))
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    val brand = GharParakhTheme.brand
    Column {
        Text(value, style = MaterialTheme.typography.headlineLarge, color = brand.onHero)
        Text(label, style = MaterialTheme.typography.labelMedium, color = brand.onHeroMuted)
    }
}

@Composable
private fun LiveScanTile(onClick: () -> Unit, modifier: Modifier) {
    val brand = GharParakhTheme.brand
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(brand.live)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(Icons.Outlined.ViewInAr, Color.White.copy(alpha = 0.18f), Color.White)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.tool_live), style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(stringResource(R.string.tool_live_desc), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
    }
}
