package com.gharparakh.roomtag

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NoPhotography
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.TagSource
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.roomIcon
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ScanStatus {
    data object Waiting : ScanStatus
    data class Found(val roomName: String) : ScanStatus
    data class OtherFlat(val flatId: String) : ScanStatus
    data class UnknownRoom(val roomCode: String) : ScanStatus
    data object NotATag : ScanStatus
    /** A room tag is in view but away from the corner marks, so it is not read. */
    data object OffCentre : ScanStatus
}

data class RoomTagScanState(
    val inspection: Inspection? = null,
    val rooms: List<FlatRoom> = emptyList(),
    val status: ScanStatus = ScanStatus.Waiting,
    /** Set once a room is chosen; the screen then returns to the hub with it. */
    val chosenRoomId: String? = null,
) {
    val flatId: String? get() = inspection?.let { FlatIds.fromLabel(it.flatLabel, it.id) }
}

class RoomTagScanViewModel(inspectionId: String, private val inspections: InspectionRepository) : ViewModel() {
    private val status = MutableStateFlow<ScanStatus>(ScanStatus.Waiting)
    private val chosen = MutableStateFlow<String?>(null)
    private val reads = StableReads(needed = 2)

    val state: StateFlow<RoomTagScanState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        status,
        chosen,
    ) { inspection, rooms, status, chosen -> RoomTagScanState(inspection, rooms, status, chosen) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RoomTagScanState())

    /** Called for every frame that saw a code. */
    fun onRead(read: QrRead) {
        val payload = read.payload
        if (payload != null) onPayload(payload, TagSource.QR)
        else if (read.offCentreTag && state.value.chosenRoomId == null && state.value.status !is ScanStatus.Found) {
            status.value = ScanStatus.OffCentre
        }
    }

    /** Immediate single-touch NFC read (NFC NDEF payloads carry hardware CRC, no camera frame debounce needed). */
    fun onNfcPayload(payload: String) {
        val s = state.value
        val flatId = s.flatId ?: return
        if (s.chosenRoomId != null || s.status is ScanStatus.Found) return
        when (val match = RoomTagResolver.resolve(payload, flatId, s.rooms)) {
            is TagMatch.Room -> {
                status.value = ScanStatus.Found(match.room.name)
                viewModelScope.launch {
                    inspections.markRoomTagged(match.room, TagSource.NFC)
                    delay(650)
                    chosen.value = match.room.id
                }
            }
            is TagMatch.OtherFlat -> status.value = ScanStatus.OtherFlat(match.flatId)
            is TagMatch.UnknownRoom -> status.value = ScanStatus.UnknownRoom(match.roomCode)
            TagMatch.NotATag -> status.value = ScanStatus.NotATag
        }
    }

    /**
     * A room tag counts once two decodes in a row agree, so one stray read cannot switch rooms;
     * holding it in view does not repeat the result. Other QR codes only show "not a room tag"
     * and do not break a tag's run.
     */
    fun onPayload(payload: String, source: TagSource = TagSource.QR) {
        val s = state.value
        val flatId = s.flatId ?: return
        if (s.chosenRoomId != null || s.status is ScanStatus.Found) return
        if (TagCodec.decode(payload) == null) {
            status.value = ScanStatus.NotATag
            return
        }
        if (!reads.offer(payload, SystemClock.elapsedRealtime())) return

        when (val match = RoomTagResolver.resolve(payload, flatId, s.rooms)) {
            is TagMatch.Room -> {
                status.value = ScanStatus.Found(match.room.name)
                viewModelScope.launch {
                    inspections.markRoomTagged(match.room, source)
                    delay(700) // Long enough to read the room name before going back.
                    chosen.value = match.room.id
                }
            }
            is TagMatch.OtherFlat -> status.value = ScanStatus.OtherFlat(match.flatId)
            is TagMatch.UnknownRoom -> status.value = ScanStatus.UnknownRoom(match.roomCode)
            TagMatch.NotATag -> status.value = ScanStatus.NotATag
        }
    }

    fun pick(room: FlatRoom) {
        chosen.value = room.id
    }
}

/** Entry point for the room tag screen: scan a room's QR code, or pick the room from the list. */
@Composable
fun RoomTagScanScreen(
    inspectionId: String,
    onBack: () -> Unit,
    onRoomChosen: (roomId: String) -> Unit,
    onOpenSheet: () -> Unit,
) {
    val vm = appViewModel(key = "roomtag:$inspectionId") { RoomTagScanViewModel(inspectionId, it.inspections) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cameraGranted = it }
    var torch by rememberSaveable { mutableStateOf(false) }
    val nfcAvailability = remember(context) { NfcRoomTagHardware.availability(context) }
    var pendingNfcWriteRoomCode by remember { mutableStateOf<String?>(null) }
    var nfcWriteFeedback by remember { mutableStateOf<String?>(null) }

    // Activate foreground NFC reader mode on NFC-capable phones (Galaxy F34, iQOO 16) while preserving QR
    val activity = context as? android.app.Activity
    androidx.compose.runtime.DisposableEffect(activity, nfcAvailability, state.flatId) {
        val handle = if (activity != null && nfcAvailability == NfcAvailability.AVAILABLE_ENABLED) {
            NfcRoomTagHardware.enableReader(
                activity = activity,
                pendingWritePayload = {
                    val code = pendingNfcWriteRoomCode
                    val fid = state.flatId
                    if (code != null && fid != null) TagCodec.encode(RoomTag(fid, code)) else null
                },
                onPayloadRead = { payload ->
                    activity.runOnUiThread { vm.onNfcPayload(payload) }
                },
                onWriteResult = { ok, msg ->
                    activity.runOnUiThread {
                        if (ok) pendingNfcWriteRoomCode = null
                        nfcWriteFeedback = msg
                    }
                },
            )
        } else {
            null
        }
        onDispose { handle?.close() }
    }

    LaunchedEffect(Unit) { if (!cameraGranted) permission.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(state.status) {
        if (state.status is ScanStatus.Found) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }
    LaunchedEffect(state.chosenRoomId) { state.chosenRoomId?.let(onRoomChosen) }

    AppScaffold(
        title = stringResource(R.string.hub_scan_room_tag),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(stringResource(R.string.scan_open_sheet), onOpenSheet, icon = Icons.Outlined.QrCode2, primary = false)
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (cameraGranted) {
                    QrCameraView(torchOn = torch, onRead = vm::onRead, modifier = Modifier.fillMaxSize())
                    ViewfinderFrame(found = state.status is ScanStatus.Found, modifier = Modifier.fillMaxSize())
                    FilledIconButton(
                        onClick = { torch = !torch },
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(52.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.55f)),
                    ) {
                        Icon(
                            if (torch) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                            contentDescription = stringResource(R.string.scan_torch),
                            tint = Color.White,
                        )
                    }
                } else {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Outlined.NoPhotography, null, tint = Color.White, modifier = Modifier.size(40.dp))
                        Text(stringResource(R.string.scan_camera_permission), color = Color.White, style = MaterialTheme.typography.bodyLarge)
                        BigButton(stringResource(R.string.scan_allow_camera), { permission.launch(Manifest.permission.CAMERA) })
                    }
                }
            }

            StatusCard(state.status)

            // NFC Hardware Readiness & Writer Status (prepared for iQOO 16, QR fallback preserved)
            val nfcBanner = when (nfcAvailability) {
                NfcAvailability.AVAILABLE_ENABLED ->
                    if (pendingNfcWriteRoomCode != null) "Tap a blank NTAG213/215 NFC sticker now to program room $pendingNfcWriteRoomCode…"
                    else "NFC Reader Active: tap an NFC room sticker or scan QR above."
                NfcAvailability.AVAILABLE_DISABLED -> "NFC hardware present (disabled in system settings) — using QR room tag fallback."
                NfcAvailability.NOT_SUPPORTED -> "NFC not present on this device — using QR room tag fallback (NFC ready for iQOO 16)."
            }
            Text(nfcBanner, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            nfcWriteFeedback?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }

            SectionHeader(stringResource(R.string.scan_pick_manual))
            val colors = MaterialTheme.colorScheme
            state.rooms.forEach { room ->
                ListRowCard(
                    title = room.name,
                    subtitle = buildString {
                        append(room.code)
                        if (room.tagSource == TagSource.NFC) append(" · Confirmed by NFC")
                        else if (room.tagSource == TagSource.QR) append(" · Confirmed by QR")
                    },
                    icon = roomIcon(room.code),
                    accent = colors.onPrimaryContainer,
                    accentContainer = colors.primaryContainer,
                    onClick = { vm.pick(room) },
                    onLongClick = if (nfcAvailability == NfcAvailability.AVAILABLE_ENABLED) {
                        { pendingNfcWriteRoomCode = room.code; nfcWriteFeedback = null }
                    } else null,
                    onLongClickLabel = "Program NFC sticker",
                    trailing = {
                        if (room.tagSource == TagSource.QR || room.tagSource == TagSource.NFC) {
                            Icon(Icons.Outlined.QrCode2, stringResource(R.string.room_tagged_qr), tint = colors.primary)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun StatusCard(status: ScanStatus) {
    val colors = MaterialTheme.colorScheme
    val (icon: ImageVector, accent: Color, text: String) = when (status) {
        ScanStatus.Waiting -> Triple(Icons.Outlined.Info, colors.onSurfaceVariant, stringResource(R.string.scan_hint))
        is ScanStatus.Found -> Triple(Icons.Outlined.CheckCircle, ResultColors.Ok, stringResource(R.string.scan_found, status.roomName))
        is ScanStatus.OtherFlat -> Triple(Icons.Outlined.WarningAmber, ResultColors.Uncertain, stringResource(R.string.scan_other_flat, status.flatId))
        is ScanStatus.UnknownRoom -> Triple(Icons.Outlined.WarningAmber, ResultColors.Uncertain, stringResource(R.string.scan_unknown_room, status.roomCode))
        ScanStatus.NotATag -> Triple(Icons.Outlined.WarningAmber, ResultColors.Uncertain, stringResource(R.string.scan_not_a_tag))
        ScanStatus.OffCentre -> Triple(Icons.Outlined.Info, colors.onSurfaceVariant, stringResource(R.string.scan_off_centre))
    }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(accent.copy(alpha = 0.12f)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = if (status is ScanStatus.Found) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
        )
    }
}

/** Corner brackets marking where to hold the code. They turn green when a room is found. */
@Composable
private fun ViewfinderFrame(found: Boolean, modifier: Modifier) {
    val color = if (found) ResultColors.Ok else Color.White
    // Inset far enough that the torch button in the top corner does not cover a bracket.
    Canvas(modifier.padding(horizontal = 76.dp, vertical = 76.dp)) {
        val len = size.minDimension * 0.18f
        val stroke = 6.dp.toPx()
        val w = size.width
        val h = size.height
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(color, Offset(x, y), Offset(x + dx * len, y), stroke, StrokeCap.Round)
            drawLine(color, Offset(x, y), Offset(x, y + dy * len), stroke, StrokeCap.Round)
        }
        corner(0f, 0f, 1f, 1f)
        corner(w, 0f, -1f, 1f)
        corner(0f, h, 1f, -1f)
        corner(w, h, -1f, -1f)
    }
}
