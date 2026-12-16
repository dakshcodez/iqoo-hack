package com.gharparakh.inspect

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.ConfidenceChip
import com.gharparakh.ui.labelRes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

data class RoomHubState(
    val inspection: Inspection? = null,
    val rooms: List<FlatRoom> = emptyList(),
    val currentRoom: FlatRoom? = null,
    val findings: List<Finding> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class RoomHubViewModel(
    inspectionId: String,
    inspections: InspectionRepository,
    findings: FindingRepository,
) : ViewModel() {
    private val selectedRoomId = MutableStateFlow<String?>(null)

    private val rooms = inspections.observeRooms(inspectionId)
    private val currentRoom = combine(rooms, selectedRoomId) { list, id -> list.firstOrNull { it.id == id } ?: list.firstOrNull() }
    private val roomFindings = currentRoom.flatMapLatest { room ->
        if (room == null) flowOf(emptyList()) else findings.observeForRoom(room.id)
    }

    val state: StateFlow<RoomHubState> =
        combine(inspections.observe(inspectionId), rooms, currentRoom, roomFindings) { inspection, list, room, found ->
            RoomHubState(inspection, list, room, found)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RoomHubState())

    fun selectRoom(roomId: String) {
        selectedRoomId.value = roomId
    }
}

@Composable
fun RoomHubScreen(
    inspectionId: String,
    onBack: () -> Unit,
    onScanRoomTag: () -> Unit,
    onTap: (roomId: String) -> Unit,
    onVision: (roomId: String) -> Unit,
    onMeasure: (roomId: String) -> Unit,
    onVoice: (roomId: String) -> Unit,
    onLiveScan: (roomId: String) -> Unit,
    onFinish: () -> Unit,
) {
    val vm = appViewModel(key = inspectionId) { RoomHubViewModel(inspectionId, it.inspections, it.findings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val room = state.currentRoom

    AppScaffold(state.inspection?.flatLabel.orEmpty(), onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(stringResource(R.string.hub_current_room), style = MaterialTheme.typography.titleMedium)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.rooms.forEach { r ->
                        FilterChip(r.id == room?.id, { vm.selectRoom(r.id) }, label = { Text(r.name) })
                    }
                }
            }
            item { BigButton(stringResource(R.string.hub_scan_room_tag), onScanRoomTag, icon = Icons.Filled.QrCodeScanner, primary = false) }

            if (room != null) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(stringResource(R.string.tool_tap), { onTap(room.id) }, Modifier.weight(1f), Icons.Filled.GraphicEq)
                        BigButton(stringResource(R.string.tool_vision), { onVision(room.id) }, Modifier.weight(1f), Icons.Filled.CameraAlt)
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(stringResource(R.string.tool_measure), { onMeasure(room.id) }, Modifier.weight(1f), Icons.Filled.Straighten, primary = false)
                        BigButton(stringResource(R.string.tool_voice), { onVoice(room.id) }, Modifier.weight(1f), Icons.Filled.Mic, primary = false)
                    }
                }
                item { BigButton(stringResource(R.string.tool_live), { onLiveScan(room.id) }, icon = Icons.Filled.ViewInAr, primary = false) }
            }

            item { Text(stringResource(R.string.hub_findings), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
            if (state.findings.isEmpty()) {
                item { Text(stringResource(R.string.hub_findings_empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(state.findings, key = { it.id }) { FindingRow(it) }

            item { BigButton(stringResource(R.string.hub_finish), onFinish, icon = Icons.Filled.Draw) }
        }
    }
}

@Composable
private fun FindingRow(finding: Finding) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(finding.type.labelRes()), style = MaterialTheme.typography.titleMedium)
                val detail = listOfNotNull(finding.surfaceLabel, finding.note.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (detail.isNotEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            finding.confidence?.let { ConfidenceChip(it, isDefect = true) }
        }
    }
}
