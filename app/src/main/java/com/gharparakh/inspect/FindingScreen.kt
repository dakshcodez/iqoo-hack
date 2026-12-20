package com.gharparakh.inspect

import android.graphics.ImageDecoder
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FindingWithEvidence
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.Measurement
import com.gharparakh.data.MeasurementKind
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.MediaKind
import com.gharparakh.data.Severity
import com.gharparakh.report.DetailRow
import com.gharparakh.report.NoticeCard
import com.gharparakh.report.shortHash
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.ConfidenceBar
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.defectTone
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.icon
import com.gharparakh.ui.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** A photo with its detection overlay (a transparent PNG drawn on the same frame), if it has one. */
data class EvidencePhoto(val photo: ImageBitmap, val overlay: ImageBitmap?)

data class FindingDetailState(
    val loaded: Boolean = false,
    /** Null once loaded means the finding was deleted. */
    val item: FindingWithEvidence? = null,
    val roomName: String? = null,
    val signed: Boolean = false,
    val photos: List<EvidencePhoto> = emptyList(),
    val audio: List<File> = emptyList(),
    /** Set when a change was refused because the inspection is signed. */
    val refused: Boolean = false,
)

class FindingViewModel(
    inspectionId: String,
    private val findingId: String,
    inspections: InspectionRepository,
    private val findings: FindingRepository,
    private val mediaStore: MediaFileStore,
) : ViewModel() {
    private val photos = MutableStateFlow<List<EvidencePhoto>>(emptyList())
    private val refused = MutableStateFlow(false)

    val state: StateFlow<FindingDetailState> = combine(
        findings.observeWithEvidence(findingId),
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        photos,
        refused,
    ) { item, inspection, rooms, photos, refused ->
        FindingDetailState(
            loaded = true,
            item = item,
            roomName = rooms.firstOrNull { it.id == item?.finding?.roomId }?.name,
            signed = inspection?.status == InspectionStatus.SIGNED,
            photos = photos,
            audio = item?.media.orEmpty().filter { it.kind == MediaKind.AUDIO }.map { mediaStore.resolve(it) },
            refused = refused,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FindingDetailState())

    init {
        // Evidence never changes after a finding is written, so decode it once, off the main thread.
        viewModelScope.launch {
            val item = findings.observeWithEvidence(findingId).first() ?: return@launch
            photos.value = withContext(Dispatchers.IO) { decodePhotos(item) }
        }
    }

    fun setType(type: FindingType) = edit { it.copy(type = type) }

    /** Tapping the selected severity again clears it. */
    fun setSeverity(severity: Severity?) = edit { it.copy(severity = severity) }

    fun saveNote(note: String) = edit { it.copy(note = note) }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            try {
                findings.delete(findingId)
                onDeleted()
            } catch (e: IllegalStateException) {
                Log.w(LOG_TAG, "finding delete refused: ${e.message}")
                refused.value = true
            }
        }
    }

    private fun edit(change: (com.gharparakh.data.Finding) -> com.gharparakh.data.Finding) {
        val current = state.value.item?.finding ?: return
        val next = change(current)
        viewModelScope.launch {
            try {
                findings.edit(findingId, next.type, next.severity, next.note)
            } catch (e: IllegalStateException) {
                Log.w(LOG_TAG, "finding edit refused: ${e.message}")
                refused.value = true
            }
        }
    }

    private fun decodePhotos(item: FindingWithEvidence): List<EvidencePhoto> {
        val overlays = item.media.filter { it.kind == MediaKind.OVERLAY }
        return item.media.filter { it.kind == MediaKind.PHOTO }.mapIndexedNotNull { i, photo ->
            val bitmap = decode(mediaStore.resolve(photo)) ?: return@mapIndexedNotNull null
            EvidencePhoto(bitmap, overlays.getOrNull(i)?.let { decode(mediaStore.resolve(it)) })
        }
    }

    /** Decodes upright (ImageDecoder applies EXIF rotation), capped at [MAX_SIDE] pixels. */
    private fun decode(file: File): ImageBitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > MAX_SIDE) {
                val s = MAX_SIDE.toFloat() / side
                decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            }
        }.asImageBitmap()
    }.onFailure { Log.w(LOG_TAG, "evidence ${file.name} not decoded", it) }.getOrNull()

    private companion object {
        const val MAX_SIDE = 1600
    }
}

/**
 * One finding, opened from the room hub or the review screen: its evidence, measurements and
 * model, plus the user's part of the review (severity, type, note) and delete. Read-only once the
 * inspection is signed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FindingScreen(inspectionId: String, findingId: String, onBack: () -> Unit, onPlaceOnPlan: () -> Unit = {}) {
    val vm = appViewModel(key = findingId) { FindingViewModel(inspectionId, findingId, it.inspections, it.findings, it.mediaStore) }
    val state by vm.state.collectAsStateWithLifecycle()
    val item = state.item

    // Deleted (here or elsewhere): nothing left to show.
    LaunchedEffect(state.loaded, item) { if (state.loaded && item == null) onBack() }
    if (item == null) {
        AppScaffold(stringResource(R.string.title_finding), onBack) {}
        return
    }
    val finding = item.finding
    val editable = !state.signed
    var note by rememberSaveable(finding.id) { mutableStateOf(finding.note) }
    val noteChanged = note.trim() != finding.note
    var confirmDelete by remember { mutableStateOf(false) }

    AppScaffold(
        title = stringResource(finding.type.labelRes()),
        onBack = onBack,
        bottomBar = {
            if (editable && noteChanged) {
                BottomActionBar { BigButton(stringResource(R.string.finding_save_note), { vm.saveNote(note) }, icon = Icons.Outlined.Save) }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(item, state.roomName)
            if (state.signed) NoticeCard(Icons.Outlined.Lock, stringResource(R.string.finding_signed_notice), MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.refused) NoticeCard(Icons.Outlined.Lock, stringResource(R.string.finding_change_refused), MaterialTheme.colorScheme.error)

            SectionHeader(stringResource(R.string.finding_severity_heading))
            Text(stringResource(R.string.finding_severity_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Severity.entries.forEach { s ->
                    val selected = finding.severity == s
                    FilterChip(
                        selected = selected,
                        onClick = { vm.setSeverity(if (selected) null else s) },
                        label = { Text(stringResource(s.labelRes())) },
                        enabled = editable,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            SectionHeader(stringResource(R.string.finding_type_heading))
            Text(stringResource(R.string.finding_type_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FindingType.entries.forEach { t ->
                    FilterChip(
                        selected = finding.type == t,
                        onClick = { vm.setType(t) },
                        label = { Text(stringResource(t.labelRes())) },
                        enabled = editable,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            finding.originalType?.let { original ->
                NoticeCard(
                    Icons.Outlined.Info,
                    stringResource(R.string.finding_type_changed, stringResource(original.labelRes())),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionHeader(stringResource(R.string.finding_note_heading))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                enabled = editable,
                placeholder = { Text(stringResource(R.string.finding_note_hint)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            SectionHeader(stringResource(R.string.finding_evidence_heading))
            Evidence(item, state)

            if (item.measurements.isNotEmpty()) {
                SectionHeader(stringResource(R.string.finding_measurements_heading))
                item.measurements.forEach { MeasurementRow(it) }
            }

            SectionHeader(stringResource(R.string.finding_plan_heading))
            Text(
                stringResource(if (finding.planX != null) R.string.finding_plan_placed else R.string.finding_plan_not_placed),
                style = MaterialTheme.typography.bodyMedium,
            )
            BigButton(
                stringResource(if (editable) R.string.finding_plan_place else R.string.finding_plan_view),
                onPlaceOnPlan,
                icon = Icons.Outlined.Map,
                primary = false,
            )

            Text(
                stringResource(limitFor(finding.type)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (editable) {
                BigButton(
                    stringResource(R.string.finding_delete),
                    { confirmDelete = true },
                    icon = Icons.Outlined.DeleteOutline,
                    primary = false,
                )
            }
            Spacer(Modifier.heightIn(min = 8.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.finding_delete_title)) },
            text = { Text(stringResource(R.string.finding_delete_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.delete(onBack) }) {
                    Text(stringResource(R.string.finding_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun Header(item: FindingWithEvidence, roomName: String?) {
    val finding = item.finding
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(finding.type.icon(), colors.errorContainer, colors.onErrorContainer, size = 52.dp, iconSize = 26.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(sourceLabel(finding.source)), style = MaterialTheme.typography.titleMedium)
                val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(finding.createdAt))
                Text(
                    listOfNotNull(roomName, time).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                finding.modelName?.let { name ->
                    Text(
                        stringResource(R.string.finding_model, listOfNotNull(name, finding.modelVersion).joinToString(" ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        val tone = defectTone(finding.confidence)
        VerdictChip(stringResource(finding.type.labelRes()), tone, icon = finding.type.icon(), large = true)
        finding.confidence?.let { c ->
            ConfidenceBar(c, stringResource(R.string.confidence_value, (c * 100).roundToInt()), tone, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Evidence(item: FindingWithEvidence, state: FindingDetailState) {
    val evidence = item.media.filter { it.kind != MediaKind.OVERLAY }
    if (evidence.isEmpty()) {
        Text(stringResource(R.string.finding_evidence_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    var showOverlay by rememberSaveable { mutableStateOf(true) }
    state.photos.forEach { p ->
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(p.photo.width.toFloat() / p.photo.height)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Image(p.photo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            if (showOverlay && p.overlay != null) {
                Image(p.overlay, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            }
        }
    }
    if (state.photos.any { it.overlay != null }) {
        FilterChip(selected = showOverlay, onClick = { showOverlay = !showOverlay }, label = { Text(stringResource(R.string.finding_show_overlay)) })
    }
    state.audio.forEach { AudioRow(it) }
    // The same hashes appear in report.json and the Verifier, so the evidence can be matched up.
    item.media.forEach { DetailRow(stringResource(hashLabel(it.kind)), shortHash(it.sha256), mono = true) }
}

@Composable
private fun AudioRow(file: File) {
    val colors = MaterialTheme.colorScheme
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(file) { onDispose { player.value?.release(); player.value = null } }
    ListRowCard(
        title = stringResource(R.string.finding_play_audio),
        subtitle = null,
        icon = Icons.Outlined.PlayArrow,
        accent = colors.onSecondaryContainer,
        accentContainer = colors.secondaryContainer,
        onClick = {
            player.value?.release()
            player.value = runCatching {
                MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    start()
                }
            }.onFailure { Log.w(LOG_TAG, "tap recording not played", it) }.getOrNull()
        },
    )
}

@Composable
private fun MeasurementRow(m: Measurement) {
    val label = stringResource(
        when (m.kind) {
            MeasurementKind.CRACK_WIDTH -> R.string.measure_crack_width
            MeasurementKind.TILT -> R.string.measure_tilt
            MeasurementKind.FLATNESS -> R.string.measure_flatness
        },
    )
    val value = if (m.low != m.high) {
        stringResource(R.string.finding_measure_range, num(m.value), m.unit, num(m.low), num(m.high))
    } else {
        "${num(m.value)} ${m.unit}"
    }
    DetailRow(label, value)
    Text(
        stringResource(R.string.finding_method, m.method),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun num(x: Double) = String.format(Locale.getDefault(), "%.2f", x)

private fun sourceLabel(source: FindingSource): Int = when (source) {
    FindingSource.VISION -> R.string.source_vision
    FindingSource.TAP -> R.string.source_tap
    FindingSource.MEASURE -> R.string.source_measure
    FindingSource.VOICE -> R.string.source_voice
    FindingSource.MANUAL -> R.string.source_manual
    FindingSource.PROMISE -> R.string.source_promise
    FindingSource.FIXTURE -> R.string.source_fixture
    FindingSource.SOUNDSENSE -> R.string.source_soundsense
}

private fun hashLabel(kind: MediaKind): Int = when (kind) {
    MediaKind.PHOTO -> R.string.finding_hash_photo
    MediaKind.OVERLAY -> R.string.finding_hash_overlay
    MediaKind.AUDIO -> R.string.finding_hash_audio
    MediaKind.PLAN -> R.string.finding_hash_plan
}

private fun limitFor(type: FindingType): Int = when (type) {
    FindingType.HOLLOW_TILE -> R.string.limit_tap
    FindingType.CRACK -> R.string.limit_crack
    else -> R.string.limit_survey
}
