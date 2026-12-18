package com.gharparakh.tap.android

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.gharparakh.livescan.WhileResumed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.ui.components.ConfidenceBar
import com.gharparakh.ui.components.PreviewSurface
import com.gharparakh.ui.components.ThemePreviews
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.VerdictTone
import com.gharparakh.tap.TapResult
import com.gharparakh.tap.TapVerdict
import kotlin.math.roundToInt

/**
 * Tap test panel (ARCHITECTURE.md 5.1), shown inside the app scaffold by com.gharparakh.tap.TapScreen.
 * Large targets for one-handed use: the other hand holds the coin. A long press on the model line
 * reveals the hidden training-data recorder.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TapPanel(
    vm: TapViewModel = viewModel(),
    modifier: Modifier = Modifier,
) {
    var showCollect by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    // Listening is tied to this screen being shown and in the foreground: it stops when the user
    // switches app or locks the phone, not only when they leave the screen.
    WhileResumed(granted, start = {
        if (granted) {
            @Suppress("MissingPermission")
            vm.start()
        }
    }, stop = { vm.stop() })

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!granted) {
            Text(stringResource(R.string.tap_mic_permission))
            Button(onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.tap_grant))
            }
            return@Column
        }
        Text(stringResource(R.string.tap_hint), style = MaterialTheme.typography.bodyMedium)

        if (state.micSilenced) {
            Text(stringResource(R.string.tap_mic_silenced), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        VerdictCard(state.spot, state.running)
        if (state.spot?.inconsistent == true) {
            Text(stringResource(R.string.tap_inconsistent), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        if (state.noisyRoom) {
            Text(stringResource(R.string.tap_noisy_room), color = MaterialTheme.colorScheme.error)
        }
        if (state.lastNotKnock) {
            Text(stringResource(if (state.lastTooQuiet) R.string.tap_too_quiet else R.string.tap_not_knock), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        if (state.lastClipped) {
            Text(stringResource(R.string.tap_clipped), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        state.lastTap?.let { Text(stringResource(R.string.tap_last_tap, verdictText(it.verdict), pct(it.confidence))) }

        SpectrogramStrip(vm.spectrogram, state.spectrogramVersion, Modifier.fillMaxWidth().height(120.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = vm::newSpot, modifier = Modifier.weight(1f).heightIn(min = 64.dp)) {
                Text(stringResource(R.string.tap_new_spot), fontSize = 18.sp)
            }
            val saved = state.saveOutcome == SaveOutcome.SAVED
            Button(
                onClick = vm::saveFinding,
                // A solid spot is not a defect, so only hollow or uncertain spots become findings.
                enabled = state.spot != null && state.spot?.verdict != TapVerdict.SOLID && !saved && !state.saving,
                modifier = Modifier.weight(1f).heightIn(min = 64.dp),
            ) { Text(stringResource(if (saved) R.string.tap_saved else R.string.tap_save_finding), fontSize = 18.sp) }
        }
        when (state.saveOutcome) {
            SaveOutcome.SIGNED -> Text(stringResource(R.string.tap_save_signed), color = MaterialTheme.colorScheme.error)
            SaveOutcome.FAILED -> Text(stringResource(R.string.tap_save_failed), color = MaterialTheme.colorScheme.error)
            else -> Unit
        }

        Text(
            stringResource(R.string.tap_model, state.modelName, state.modelVersion),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { showCollect = !showCollect }),
        )
        if (state.modelVersion.endsWith("uncalibrated")) {
            Text(stringResource(R.string.tap_model_uncalibrated), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        state.onsetToResultMs?.let { total ->
            Text(stringResource(R.string.tap_latency, total.roundToInt(), state.processingMs ?: 0.0), style = MaterialTheme.typography.bodySmall)
        }
        state.capture?.let { c ->
            val floor = state.noiseFloorDbfs.takeIf { it.isFinite() }?.roundToInt() ?: -99
            Text(stringResource(R.string.tap_audio_info, c.source, c.sampleRate, floor), style = MaterialTheme.typography.bodySmall)
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(stringResource(R.string.tap_limits), style = MaterialTheme.typography.bodySmall)

        if (showCollect) CollectPanel(state, vm)
    }
}

@Composable
internal fun VerdictCard(result: TapResult?, running: Boolean) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (result == null) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(40.dp))
                Text(if (running) stringResource(R.string.tap_waiting) else "—", color = colors.onSurfaceVariant, fontSize = 22.sp)
            } else {
                val tone = result.verdict.tone()
                VerdictChip(verdictText(result.verdict), tone, large = true)
                // An Uncertain spot's number is the model's score, not confidence (DECISIONS.md,
                // Live Scan 2026-12-18): no bar, no %. The reason is shown under the card.
                if (result.verdict == TapVerdict.UNCERTAIN) {
                    Text(
                        pluralStringResource(R.plurals.tap_spot_uncertain_summary, result.tapCount, result.tapCount),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    return@Column
                }
                ConfidenceBar(
                    result.confidence.toFloat(),
                    stringResource(R.string.tap_confidence, pct(result.confidence)),
                    tone,
                    Modifier.fillMaxWidth(),
                )
                Text(
                    pluralStringResource(R.plurals.tap_spot_summary, result.tapCount, verdictText(result.verdict), pct(result.confidence), result.tapCount),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private fun TapVerdict.tone(): VerdictTone = when (this) {
    TapVerdict.SOLID -> VerdictTone.OK
    TapVerdict.HOLLOW -> VerdictTone.DEFECT
    TapVerdict.UNCERTAIN -> VerdictTone.UNCERTAIN
}

@Composable
private fun verdictText(v: TapVerdict) = stringResource(
    when (v) {
        TapVerdict.SOLID -> R.string.tap_verdict_solid
        TapVerdict.HOLLOW -> R.string.tap_verdict_hollow
        TapVerdict.UNCERTAIN -> R.string.tap_verdict_uncertain
    }
)

private fun pct(x: Double) = (x * 100).roundToInt()

/** Scrolling spectrogram: time runs left to right, low frequencies at the bottom, taps marked in white. */
@Composable
fun SpectrogramStrip(history: SpectrogramHistory, version: Long, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color.Black, RoundedCornerShape(8.dp))) {
        @Suppress("UNUSED_EXPRESSION") version // redraw when new columns arrive
        val cols = history.columns
        val bins = history.bins
        val cw = size.width / cols
        val bh = size.height / bins
        synchronized(history) {
            for (i in 0 until cols) {
                val col = history.data[(history.head + 1 + i) % cols]
                for (b in 0 until bins) {
                    val t = ((col[b] + 100f) / 70f).coerceIn(0f, 1f) // -100..-30 dB mapped to 0..1
                    if (t <= 0.02f) continue
                    drawRect(heat(t), Offset(i * cw, size.height - (b + 1) * bh), Size(cw + 0.5f, bh + 0.5f))
                }
            }
            val oldest = history.written - cols
            for (mark in history.tapMarks) {
                val x = (mark - oldest) * cw
                if (x in 0f..size.width) drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
            }
        }
    }
}

private fun heat(t: Float): Color = when {
    t < 0.33f -> Color(0f, 0f, t * 3f)
    t < 0.66f -> Color((t - 0.33f) * 3f, 0f, 1f - (t - 0.33f) * 3f)
    else -> Color(1f, (t - 0.66f) * 3f, 0f)
}

@Composable
private fun CollectPanel(state: TapUiState, vm: TapViewModel) {
    var label by rememberSaveable { mutableStateOf("solid") }
    var spot by rememberSaveable { mutableStateOf("s01") }
    var surface by rememberSaveable { mutableStateOf("floor-tile") }
    var tool by rememberSaveable { mutableStateOf("coin") }
    var position by rememberSaveable { mutableStateOf("handheld") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.tap_collect_title), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("solid", "hollow").forEach { l -> FilterChip(selected = label == l, onClick = { label = l }, label = { Text(l) }) }
            }
            OutlinedTextField(spot, { spot = it }, label = { Text(stringResource(R.string.tap_collect_spot)) }, singleLine = true)
            OutlinedTextField(surface, { surface = it }, label = { Text(stringResource(R.string.tap_collect_surface)) }, singleLine = true)
            OutlinedTextField(tool, { tool = it }, label = { Text(stringResource(R.string.tap_collect_tool)) }, singleLine = true)
            OutlinedTextField(position, { position = it }, label = { Text(stringResource(R.string.tap_collect_position)) }, singleLine = true)
            if (state.collecting == null) {
                Button(onClick = { vm.startCollecting(CollectLabels(label, spot, surface, tool, position)) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.tap_collect_start))
                }
            } else {
                OutlinedButton(onClick = vm::stopCollecting, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.tap_collect_stop))
                }
            }
            state.collectDir?.let { Text(pluralStringResource(R.plurals.tap_collect_count, state.collected, state.collected, it), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@ThemePreviews
@Composable
private fun VerdictCardPreview() = PreviewSurface {
    VerdictCard(null, running = true)
    VerdictCard(TapResult(TapVerdict.HOLLOW, pHollow = 0.86, confidence = 0.86, tapCount = 4), running = true)
    VerdictCard(TapResult(TapVerdict.SOLID, pHollow = 0.08, confidence = 0.92, tapCount = 3), running = true)
    VerdictCard(TapResult(TapVerdict.UNCERTAIN, pHollow = 0.15, confidence = 0.7, tapCount = 5), running = true)
}
