package com.gharparakh.tap.soundsense

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DoorFront
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.livescan.WhileResumed
import com.gharparakh.tap.TileScreeningVerdict
import com.gharparakh.tap.android.SpectrogramStrip
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.ConfidenceBar
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.VerdictTone
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SoundSenseScreen(
    inspectionId: String,
    initialRoomId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val vm: SoundSenseViewModel = viewModel(
        key = "soundsense-$inspectionId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SoundSenseViewModel(context.applicationContext as android.app.Application, inspectionId, initialRoomId) as T
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    WhileResumed(
        granted,
        start = {
            if (granted) {
                @Suppress("MissingPermission")
                vm.startListening()
            }
        },
        stop = { vm.stopListening() },
    )

    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            player.value?.release()
            player.value = null
        }
    }

    fun playFile(file: File) {
        player.value?.release()
        player.value = runCatching {
            MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                start()
            }
        }.getOrNull()
    }

    fun playBytes(bytes: ByteArray) {
        val temp = File(context.cacheDir, "soundsense_preview.wav")
        FileOutputStream(temp).use { it.write(bytes) }
        playFile(temp)
    }

    AppScaffold(title = stringResource(R.string.title_soundsense), onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!granted) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.tap_mic_permission), style = MaterialTheme.typography.bodyLarge)
                        BigButton(stringResource(R.string.tap_grant), { launcher.launch(Manifest.permission.RECORD_AUDIO) }, icon = Icons.Outlined.GraphicEq)
                    }
                }
                return@Column
            }

            // Room selector pills
            if (state.rooms.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.rooms, key = { it.id }) { room ->
                        FilterChip(
                            selected = room.id == state.activeRoom?.id,
                            onClick = { vm.selectRoom(room.id) },
                            label = { Text(room.name) },
                        )
                    }
                }
            }

            // Mode switcher: TileTap | DoorCheck | WaterFlow
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val modes = listOf(
                    Triple(SoundSenseMode.TILE_TAP, stringResource(R.string.soundsense_tab_tiletap), Icons.Outlined.GridView),
                    Triple(SoundSenseMode.DOOR_CHECK, stringResource(R.string.soundsense_tab_door), Icons.Outlined.DoorFront),
                    Triple(SoundSenseMode.WATER_FLOW, stringResource(R.string.soundsense_tab_water), Icons.Outlined.WaterDrop),
                )
                modes.forEachIndexed { index, (mode, label, icon) ->
                    SegmentedButton(
                        selected = state.mode == mode,
                        onClick = { vm.setMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    ) {
                        Text(label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            state.error?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // Live Dual Audio Telemetry: Waveform Oscilloscope + Scrolling STFT Spectrogram
            AcousticMonitorCard(state, vm)

            when (state.mode) {
                SoundSenseMode.TILE_TAP -> TileTapSection(state, vm, onPlayFile = ::playFile)
                SoundSenseMode.DOOR_CHECK -> DoorCheckSection(state, vm, onPlayBytes = ::playBytes)
                SoundSenseMode.WATER_FLOW -> WaterFlowSection(state, vm, onPlayBytes = ::playBytes)
            }
        }
    }
}

@Composable
private fun AcousticMonitorCard(state: SoundSenseUiState, vm: SoundSenseViewModel) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF14191A)),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (state.listening && !state.micSilenced) Color(0xFF3DDC84) else ResultColors.Defect),
                    )
                    Text(
                        text = state.capture?.let { "${it.source} · ${it.sampleRate / 1000} kHz" } ?: stringResource(R.string.soundsense_dsp_standby),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
                val floorText = state.noiseFloorDbfs.takeIf { it.isFinite() }?.let { stringResource(R.string.soundsense_floor_dbfs, it.roundToInt()) } ?: stringResource(R.string.soundsense_calibrating)
                Text(floorText, style = MaterialTheme.typography.labelSmall, color = Color(0xFFB0BEC5))
            }

            WaveformStrip(vm.waveform, state.waveVersion, Modifier.fillMaxWidth().height(48.dp))
            SpectrogramStrip(vm.spectrogram, state.spectrogramVersion, Modifier.fillMaxWidth().height(84.dp))

            if (state.micSilenced) {
                Text(stringResource(R.string.tap_mic_silenced), color = Color(0xFFFF8A80), style = MaterialTheme.typography.bodySmall)
            } else if (state.noisyRoom) {
                Text(stringResource(R.string.tap_noisy_room), color = Color(0xFFFFD54F), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WaveformStrip(history: WaveformHistory, version: Long, modifier: Modifier = Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0E0F))) {
        @Suppress("UNUSED_EXPRESSION") version
        val n = history.points
        val dx = size.width / n.coerceAtLeast(1)
        val midY = size.height / 2f
        val pathTop = Path()
        val pathBot = Path()
        synchronized(history) {
            for (i in 0 until n) {
                val amp = history.peaks[(history.head + 1 + i) % n].coerceIn(0f, 1f)
                // Boost quiet signals nonlinearly for visual responsiveness
                val scaled = kotlin.math.sqrt(amp) * midY * 0.92f
                val x = i * dx
                if (i == 0) {
                    pathTop.moveTo(x, midY - scaled)
                    pathBot.moveTo(x, midY + scaled)
                } else {
                    pathTop.lineTo(x, midY - scaled)
                    pathBot.lineTo(x, midY + scaled)
                }
            }
        }
        drawLine(Color(0xFF263238), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1f)
        drawPath(pathTop, Color(0xFF4DD0E1), style = Stroke(width = 2f))
        drawPath(pathBot, Color(0xFF26C6DA).copy(alpha = 0.65f), style = Stroke(width = 1.5f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TileTapSection(
    state: SoundSenseUiState,
    vm: SoundSenseViewModel,
    onPlayFile: (File) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val brand = GharParakhTheme.brand
    val summary = state.summary
    val selected = state.selectedCell

    // Room-level summary & anomaly heatmap header
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(brand.hero)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(
                    stringResource(R.string.tiletap_room_anomaly),
                    style = MaterialTheme.typography.labelMedium,
                    color = brand.onHeroMuted,
                )
                Text(
                    String.format(Locale.US, "%.1f%%", summary.anomalyPercent),
                    style = MaterialTheme.typography.headlineLarge,
                    color = brand.onHero,
                )
            }
            Pill(
                stringResource(R.string.tiletap_tested_count, summary.testedTiles, summary.totalTiles),
                Color.White.copy(alpha = 0.18f),
                brand.onHero,
            )
        }
        Text(
            stringResource(R.string.tiletap_counts_line, summary.solidCount, summary.uncertainCount, summary.anomalyCount),
            style = MaterialTheme.typography.bodySmall,
            color = brand.onHeroMuted,
            maxLines = 1,
        )
        Text(
            text = if (summary.baselineCount == 0) {
                stringResource(R.string.tiletap_guide_baseline)
            } else {
                stringResource(R.string.tiletap_guide_active, selected?.tileNumber ?: "T1")
            },
            style = MaterialTheme.typography.bodySmall,
            color = brand.onHero,
        )
    }

    state.lastTapWarning?.let { warn ->
        Card(colors = CardDefaults.cardColors(containerColor = colors.errorContainer)) {
            Text(warn, color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
        }
    }

    // Grid layout & tile material chips
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.tiletap_grid_size),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        listOf(3 to 3, 4 to 4, 5 to 4, 6 to 4).forEach { (r, c) ->
            FilterChip(
                selected = state.gridRows == r && state.gridCols == c,
                onClick = { vm.setGridDimensions(r, c) },
                enabled = !state.signed,
                label = { Text("${r}×${c}", maxLines = 1, softWrap = false) },
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Vitrified 600x600", "Ceramic 300x450", "Porcelain 800x800", "Marble/Granite").forEach { kind ->
            val kindLabel = stringResource(tileTypeRes(kind))
            FilterChip(
                selected = state.tileType == kind,
                onClick = { vm.setTileMeta(tileType = kind) },
                label = { Text(kindLabel) },
            )
        }
    }

    // Visual Centrepiece: Interactive Acoustic Tile Integrity Heatmap Grid
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val byPos = state.cells.associateBy { it.rowIndex to it.colIndex }
            for (r in 0 until state.gridRows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in 0 until state.gridCols) {
                        val cell = byPos[r to c]
                        if (cell != null) {
                            TileHeatmapCell(
                                cell = cell,
                                isSelected = cell.id == selected?.id,
                                onClick = { vm.selectTile(cell.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            // Legend
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                LegendDot(ResultColors.Ok, stringResource(R.string.tiletap_legend_solid))
                LegendDot(ResultColors.Uncertain, stringResource(R.string.tiletap_legend_uncertain))
                LegendDot(ResultColors.Defect, stringResource(R.string.tiletap_legend_anomaly))
            }
        }
    }

    // Selected Tile Inspector Card
    if (selected != null) {
        SelectedTileInspector(
            cell = selected,
            state = state,
            vm = vm,
            onPlay = {
                vm.resolveAudioFile(selected.audioPath)?.let(onPlayFile)
            },
        )
    }

    // Export room tile map to signed report findings
    if (!state.signed && summary.testedTiles > 0) {
        BigButton(
            text = stringResource(if (state.exportedToReport) R.string.tiletap_exported else R.string.tiletap_export_report),
            onClick = vm::exportTileMapToReport,
            icon = if (state.exportedToReport) Icons.Outlined.CheckCircle else Icons.Outlined.Save,
            enabled = !state.exportedToReport && !state.exporting,
        )
    }

    Text(
        text = state.lastLatencyMs?.let { stringResource(R.string.tiletap_mode_last_tap, state.screeningModeLabel, it.roundToInt()) }
            ?: stringResource(R.string.tiletap_mode_line, state.screeningModeLabel),
        style = MaterialTheme.typography.labelSmall,
        color = colors.onSurfaceVariant,
    )
    Text(stringResource(R.string.tiletap_disclaimer), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun TileHeatmapCell(
    cell: TileInspectionCell,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when (cell.verdict) {
        TileScreeningVerdict.SOLID_BASELINE.name -> ResultColors.Ok to ResultColors.OnOk
        TileScreeningVerdict.UNCERTAIN.name -> ResultColors.Uncertain to ResultColors.OnUncertain
        TileScreeningVerdict.ACOUSTIC_ANOMALY.name -> ResultColors.Defect to ResultColors.OnDefect
        else -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    val borderMod = if (isSelected) {
        Modifier.border(3.dp, colors.onBackground, RoundedCornerShape(14.dp))
    } else {
        Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(14.dp))
    }
    Box(
        modifier = modifier
            .aspectRatio(1.1f)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(borderMod)
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(cell.tileNumber, style = MaterialTheme.typography.labelLarge, color = fg, fontWeight = FontWeight.Bold)
                if (cell.isBaseline) {
                    Icon(Icons.Outlined.Star, contentDescription = stringResource(R.string.tiletap_baseline_cd), tint = fg, modifier = Modifier.size(14.dp))
                }
            }
            if (cell.sampleCount > 0) {
                Text(
                    if (cell.verdict == TileScreeningVerdict.UNCERTAIN.name) "?" else "${(cell.confidence * 100).roundToInt()}%",
                    style = MaterialTheme.typography.titleSmall,
                    color = fg,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(stringResource(R.string.tiletap_cell_tap), style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.75f))
            }
            // 3-tap progress dots
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 1..3) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (i <= cell.sampleCount) fg else fg.copy(alpha = 0.28f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedTileInspector(
    cell: TileInspectionCell,
    state: SoundSenseUiState,
    vm: SoundSenseViewModel,
    onPlay: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val history = state.selectedHistory
    val tone = when (cell.verdict) {
        TileScreeningVerdict.SOLID_BASELINE.name -> VerdictTone.OK
        TileScreeningVerdict.ACOUSTIC_ANOMALY.name -> VerdictTone.DEFECT
        else -> VerdictTone.UNCERTAIN
    }
    val verdictLabel = when (cell.verdict) {
        TileScreeningVerdict.SOLID_BASELINE.name -> stringResource(R.string.tiletap_verdict_solid)
        TileScreeningVerdict.ACOUSTIC_ANOMALY.name -> stringResource(R.string.tiletap_verdict_anomaly)
        TileScreeningVerdict.UNCERTAIN.name -> stringResource(R.string.tiletap_verdict_uncertain)
        else -> stringResource(R.string.tiletap_verdict_untested)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tiletap_inspector_title, cell.tileNumber, cell.sampleCount), style = MaterialTheme.typography.titleLarge)
                if (cell.verdict != TileScreeningVerdict.UNTESTED.name) {
                    VerdictChip(verdictLabel, tone)
                }
            }

            if (cell.sampleCount > 0) {
                ConfidenceBar(
                    cell.confidence.toFloat(),
                    stringResource(R.string.tiletap_confidence_line, (cell.confidence * 100).roundToInt(), (cell.anomalyScore * 100).roundToInt()),
                    tone,
                    Modifier.fillMaxWidth(),
                )
            }

            // Individual tap history
            if (history.isNotEmpty()) {
                history.forEach { h ->
                    Text(
                        text = stringResource(
                            R.string.tiletap_sample_line,
                            h.sampleNumber,
                            h.anomalyScore * 100,
                            h.decayMs,
                            h.dominantHz,
                            h.bandwidthHz,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (cell.audioPath != null) {
                    OutlinedButton(onClick = onPlay, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tiletap_play))
                    }
                }
                if (!state.signed && cell.sampleCount > 0) {
                    OutlinedButton(onClick = vm::retestSelectedTile, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.tiletap_retest))
                    }
                }
            }

            if (!state.signed && cell.sampleCount > 0) {
                OutlinedButton(
                    onClick = vm::toggleBaselineSelectedTile,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (cell.isBaseline) R.string.tiletap_unset_baseline else R.string.tiletap_set_baseline))
                }

                // Physical sample labelling interface (Phase 3.1)
                val sampleId = "${state.activeRoom?.code ?: "RM"}-${cell.tileNumber}"
                SectionHeader(stringResource(R.string.tiletap_dataset_heading, sampleId))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Center", "Corner", "Edge").forEach { pos ->
                        val posLabel = stringResource(tapPositionRes(pos))
                        FilterChip(selected = state.tapPosition == pos, onClick = { vm.setTileMeta(tapPosition = pos) }, label = { Text(stringResource(R.string.tiletap_pos_chip, posLabel)) })
                    }
                    listOf("Soft", "Medium", "Firm").forEach { force ->
                        val forceLabel = stringResource(tapForceRes(force))
                        FilterChip(selected = state.tapForce == force, onClick = { vm.setTileMeta(tapForce = force) }, label = { Text(stringResource(R.string.tiletap_force_chip, forceLabel)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { vm.labelSelectedTileSample(isHollow = false) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tiletap_label_solid))
                    }
                    OutlinedButton(onClick = { vm.labelSelectedTileSample(isHollow = true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tiletap_label_hollow))
                    }
                }
                if (state.labelledSampleCount > 0) {
                    Text(
                        pluralStringResource(R.plurals.tiletap_saved_samples, state.labelledSampleCount, state.labelledSampleCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = ResultColors.Ok,
                    )
                }
            }
        }
    }
}

@Composable
private fun DoorCheckSection(
    state: SoundSenseUiState,
    vm: SoundSenseViewModel,
    onPlayBytes: (ByteArray) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.doorcheck_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.doorcheck_subtitle), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)

            OutlinedTextField(
                value = state.doorFixtureLabel,
                onValueChange = { vm.updateDoorForm(label = it) },
                label = { Text(stringResource(R.string.doorcheck_unit_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (state.clipRecording) {
                Text(stringResource(R.string.doorcheck_recording), fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { state.clipProgress }, modifier = Modifier.fillMaxWidth())
            } else {
                Button(
                    onClick = { vm.startGuidedClip(4) },
                    enabled = !state.signed && state.listening,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Icon(Icons.Outlined.GraphicEq, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.doorcheck_record_start))
                }
            }

            state.clipMetrics?.let { m ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.doorcheck_clip_metrics, m.durationSec, m.peakDbfs, m.crestDb),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    state.clipWavBytes?.let { bytes ->
                        OutlinedButton(onClick = { onPlayBytes(bytes) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.soundsense_play))
                        }
                    }
                }
            }

            CheckToggleRow(stringResource(R.string.doorcheck_toggle_smooth), state.doorSmoothOperation) { vm.updateDoorForm(smooth = it) }
            CheckToggleRow(stringResource(R.string.doorcheck_toggle_lock), state.doorLockConfirmed) { vm.updateDoorForm(lockOk = it) }
            CheckToggleRow(stringResource(R.string.doorcheck_toggle_sound), state.doorAbnormalSound) { vm.updateDoorForm(abnormalSound = it) }
            CheckToggleRow(stringResource(R.string.doorcheck_toggle_damage), state.doorVisibleDamage) { vm.updateDoorForm(damage = it) }

            OutlinedTextField(
                value = state.doorNote,
                onValueChange = { vm.updateDoorForm(note = it) },
                label = { Text(stringResource(R.string.doorcheck_observation)) },
                modifier = Modifier.fillMaxWidth(),
            )

            Text(stringResource(R.string.doorcheck_disclaimer), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

            BigButton(
                text = if (state.doorSaved) stringResource(R.string.soundsense_saved_to_report) else stringResource(R.string.doorcheck_save),
                onClick = vm::saveDoorCheckFinding,
                icon = if (state.doorSaved) Icons.Outlined.CheckCircle else Icons.Outlined.Save,
                enabled = !state.signed && !state.doorSaved,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaterFlowSection(
    state: SoundSenseUiState,
    vm: SoundSenseViewModel,
    onPlayBytes: (ByteArray) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.waterflow_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.waterflow_subtitle), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)

            OutlinedTextField(
                value = state.waterFixtureLabel,
                onValueChange = { vm.updateWaterForm(label = it) },
                label = { Text(stringResource(R.string.waterflow_point_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = vm::playControlledStereoPing,
                    enabled = !state.playingTone,
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.waterflow_ping))
                }
                Button(
                    onClick = { vm.startGuidedClip(4) },
                    enabled = !state.signed && state.listening && !state.clipRecording,
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                ) {
                    Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.waterflow_record_short))
                }
            }

            if (state.clipRecording) {
                LinearProgressIndicator(progress = { state.clipProgress }, modifier = Modifier.fillMaxWidth())
            }

            state.clipMetrics?.let { m ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.waterflow_clip_metrics, m.durationSec, m.rmsDbfs, m.zeroCrossingsHz),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    state.clipWavBytes?.let { bytes ->
                        OutlinedButton(onClick = { onPlayBytes(bytes) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.soundsense_play))
                        }
                    }
                }
            }

            Text(stringResource(R.string.waterflow_condition_heading), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Normal steady flow",
                    "Audible water hammer / knock",
                    "Hissing / suspected pipe leak",
                    "Slow drainage / gurgling",
                    "Low pressure / sputter",
                ).forEach { cond ->
                    val condLabel = stringResource(waterConditionRes(cond))
                    FilterChip(
                        selected = state.waterCondition == cond,
                        onClick = { vm.updateWaterForm(condition = cond) },
                        label = { Text(condLabel) },
                    )
                }
            }

            CheckToggleRow(stringResource(R.string.waterflow_toggle_leak), state.waterLeakObserved) { vm.updateWaterForm(leak = it) }
            CheckToggleRow(stringResource(R.string.waterflow_toggle_confirmed), state.waterUserConfirmed) { vm.updateWaterForm(confirmed = it) }

            OutlinedTextField(
                value = state.waterNote,
                onValueChange = { vm.updateWaterForm(note = it) },
                label = { Text(stringResource(R.string.waterflow_notes_builder)) },
                modifier = Modifier.fillMaxWidth(),
            )

            BigButton(
                text = if (state.waterSaved) stringResource(R.string.soundsense_saved_to_report) else stringResource(R.string.waterflow_save),
                onClick = vm::saveWaterFlowFinding,
                icon = if (state.waterSaved) Icons.Outlined.CheckCircle else Icons.Outlined.Save,
                enabled = !state.signed && state.waterUserConfirmed && !state.waterSaved,
            )
        }
    }
}

// Stored values (tile type, tap position/force, water condition) stay as the English keys used in the
// dataset and report; only the label shown to the user is localised.
@androidx.annotation.StringRes
private fun tileTypeRes(kind: String): Int = when (kind) {
    "Vitrified 600x600" -> R.string.tiletap_type_vitrified
    "Ceramic 300x450" -> R.string.tiletap_type_ceramic
    "Porcelain 800x800" -> R.string.tiletap_type_porcelain
    else -> R.string.tiletap_type_marble
}

@androidx.annotation.StringRes
private fun tapPositionRes(pos: String): Int = when (pos) {
    "Corner" -> R.string.tiletap_pos_corner
    "Edge" -> R.string.tiletap_pos_edge
    else -> R.string.tiletap_pos_center
}

@androidx.annotation.StringRes
private fun tapForceRes(force: String): Int = when (force) {
    "Soft" -> R.string.tiletap_force_soft
    "Firm" -> R.string.tiletap_force_firm
    else -> R.string.tiletap_force_medium
}

@androidx.annotation.StringRes
private fun waterConditionRes(cond: String): Int = when (cond) {
    "Audible water hammer / knock" -> R.string.waterflow_cond_hammer
    "Hissing / suspected pipe leak" -> R.string.waterflow_cond_hiss
    "Slow drainage / gurgling" -> R.string.waterflow_cond_gurgle
    "Low pressure / sputter" -> R.string.waterflow_cond_lowpressure
    else -> R.string.waterflow_cond_normal
}

@Composable
private fun CheckToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
