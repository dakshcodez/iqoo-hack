package com.gharparakh.livescan

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.geo.Level
import com.gharparakh.geo.Tilt
import com.gharparakh.geo.android.Bubble
import com.gharparakh.geo.android.GravityReading
import com.gharparakh.geo.android.LevelSensor
import com.gharparakh.tap.TapVerdict
import com.gharparakh.tap.android.SpectrogramStrip
import com.gharparakh.tap.android.TapFindingWriter
import com.gharparakh.tap.android.TapViewModel
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.TelemetryLog
import com.gharparakh.telemetry.TelemetrySample
import com.gharparakh.telemetry.ThermalGovernor
import com.gharparakh.telemetry.VisionRate
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.theme.ResultColors
import com.gharparakh.vision.android.VisionFindingWriter
import com.gharparakh.vision.android.VisionViewModel
import com.gharparakh.vision.android.VisionViewfinder
import com.gharparakh.vision.android.rememberVisionCamera
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the status strip shows, refreshed once a second. */
private data class Vitals(
    val heapMb: Float = 0f,
    val availMb: Long = 0,
    val batteryC: Float? = null,
    val headroom: Float? = null,
    val rate: VisionRate = VisionRate.FULL,
    val reason: String = "",
)

/**
 * Live Scan (ARCHITECTURE.md 5.7): the VisionInspect pipeline, the TapSound pipeline and the
 * level sensor running together, with measured telemetry and thermal back-off. Each part is the
 * same code as its own screen, so results here match the individual screens.
 */
@Composable
fun LiveScanScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val container = appContainer()
    val vision: VisionViewModel = viewModel()
    val tap: TapViewModel = viewModel()
    LaunchedEffect(inspectionId, roomId) {
        vision.findingSink = VisionFindingWriter(container.findings, container.mediaStore, inspectionId, roomId)
        tap.findingSink = TapFindingWriter(container.findings, container.mediaStore, inspectionId, roomId)
    }

    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has(Manifest.permission.CAMERA) && has(Manifest.permission.RECORD_AUDIO)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.all { it } }

    AppScaffold(stringResource(R.string.title_live), onBack) { padding ->
        if (!granted) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.live_permissions))
                Button(
                    onClick = { launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) { Text(stringResource(R.string.live_grant)) }
            }
        } else {
            LiveScanContent(vision, tap, Modifier.padding(padding))
        }
    }
}

@Composable
private fun LiveScanContent(vision: VisionViewModel, tap: TapViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val telemetry = appContainer().telemetry
    val vState by vision.state.collectAsStateWithLifecycle()
    val tState by tap.state.collectAsStateWithLifecycle()
    val thermal by telemetry.thermal.collectAsStateWithLifecycle()
    val cam = rememberVisionCamera(vision)

    var gravity by remember { mutableStateOf<GravityReading?>(null) }
    val level = remember { LevelSensor(context) { gravity = it } }
    // Microphone and level sensor run only while Live Scan is in the foreground. The camera is
    // bound to the same lifecycle by CameraX.
    WhileResumed(Unit, start = {
        level.start()
        @Suppress("MissingPermission")
        tap.start()
    }, stop = {
        level.stop()
        tap.stop()
    })
    DisposableEffect(Unit) {
        onDispose { vision.setMinFrameInterval(0) }
    }

    // Telemetry and back-off, once a second. The full-rate frame time is remembered so HALF really halves fps.
    var vitals by remember { mutableStateOf(Vitals()) }
    val log = remember { TelemetryLog(context, "livescan") }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        val start = SystemClock.elapsedRealtime()
        var fullFrameMs: Double? = null
        var current = VisionRate.FULL
        // Sample only while the screen is in the foreground; the loop is cancelled on pause and
        // resumes with the same back-off state, so the log has no rows from the background.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val battery = telemetry.batteryTemperatureC()
                val decision = ThermalGovernor.decide(telemetry.thermal.value, battery)
                val frame = vision.state.value.frame
                if (current == VisionRate.FULL && frame != null && frame.fps > 0) fullFrameMs = 1000.0 / frame.fps
                if (decision.rate != current) {
                    Log.i(LOG_TAG, "livescan back-off ${current} -> ${decision.rate} (${decision.reason})")
                    current = decision.rate
                    vision.setMinFrameInterval(ThermalGovernor.minIntervalMs(current, fullFrameMs))
                }
                vitals = Vitals(telemetry.appHeapMb(), telemetry.availableSystemMemoryMb(), battery, telemetry.thermalHeadroom(), current, decision.reason)
                log.append(
                    TelemetrySample(
                        SystemClock.elapsedRealtime() - start, "livescan", frame?.fps, frame?.modelMs, frame?.sceneMs,
                        frame?.backend ?: "none", vitals.heapMb, vitals.availMb, battery, telemetry.batteryPercent(),
                        telemetry.thermal.value, vitals.headroom, current,
                    )
                )
                delay(1000)
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        VisionViewfinder(cam, vState, Modifier.weight(1f).fillMaxWidth())
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vitals.rate != VisionRate.FULL) {
                Text(
                    stringResource(if (vitals.rate == VisionRate.PAUSED) R.string.live_backoff_paused else R.string.live_backoff_half, vitals.reason),
                    color = Color.Black, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().background(ResultColors.Uncertain, RoundedCornerShape(8.dp)).padding(8.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val tilt: Tilt? = gravity?.let { Level.onWall(it.x, it.y, it.z) }
                Bubble(tilt, Modifier.size(72.dp))
                Column(Modifier.weight(1f)) {
                    if (tState.micSilenced) {
                        Text(stringResource(R.string.tap_mic_silenced), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                    } else {
                        TapChip(tState.spot?.verdict, tState.spot?.confidence, tState.running)
                        if (tState.lastClipped) {
                            Text(stringResource(R.string.tap_clipped), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    tilt?.let { t ->
                        Text(
                            stringResource(R.string.live_tilt, t.pitchDeg, t.rollDeg),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (abs(t.pitchDeg) <= 2 && abs(t.rollDeg) <= 2) ResultColors.Ok else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            SpectrogramStrip(tap.spectrogram, tState.spectrogramVersion, Modifier.fillMaxWidth().height(56.dp))
            Text(
                stringResource(
                    R.string.live_vitals,
                    vitals.heapMb.roundToInt(), vitals.availMb,
                    vitals.batteryC?.let { "%.1f°C".format(it) } ?: "—",
                    thermal.name.lowercase(),
                    vitals.headroom?.let { "%.2f".format(it) } ?: "—",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = tap::newSpot, Modifier.weight(1f).heightIn(min = 60.dp)) { Text(stringResource(R.string.tap_new_spot)) }
                OutlinedButton(
                    onClick = tap::saveFinding,
                    enabled = tState.spot != null && tState.spot?.verdict != TapVerdict.SOLID && !tState.saving,
                    modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                ) { Text(stringResource(R.string.live_save_tap)) }
                Button(onClick = { vision.capture(cam.imageCapture) }, enabled = !vState.capturing, modifier = Modifier.weight(1f).heightIn(min = 60.dp)) {
                    Text(stringResource(if (vState.capturing) R.string.vision_capturing else R.string.vision_capture))
                }
            }
            Text(stringResource(R.string.live_limits), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TapChip(verdict: TapVerdict?, confidence: Double?, running: Boolean) {
    val (bg, fg, text) = when (verdict) {
        TapVerdict.HOLLOW -> Triple(ResultColors.Defect, Color.White, stringResource(R.string.tap_verdict_hollow))
        TapVerdict.SOLID -> Triple(ResultColors.Ok, Color.White, stringResource(R.string.tap_verdict_solid))
        TapVerdict.UNCERTAIN -> Triple(ResultColors.Uncertain, Color.Black, stringResource(R.string.tap_verdict_uncertain))
        null -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(if (running) R.string.live_tap_waiting else R.string.live_tap_off))
    }
    val pct = confidence?.let { " ${(it * 100).roundToInt()}%" }.orEmpty()
    Text(
        stringResource(R.string.live_tap_label) + " " + text + pct,
        color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().background(bg, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
