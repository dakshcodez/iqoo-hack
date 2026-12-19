package com.gharparakh.room3d.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.gharparakh.R
import com.gharparakh.room3d.CaptureFlow
import com.gharparakh.room3d.CaptureMessage
import com.gharparakh.room3d.CaptureStep
import com.gharparakh.room3d.ManualSize
import com.gharparakh.room3d.RoomGeometry
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.components.BigButton
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import kotlinx.coroutines.delay
import java.util.Locale

/** Why AR capture handed over to the typed room size. */
enum class ArFallback { UNSUPPORTED, DECLINED, FAILED }

private const val START_TIMEOUT_MS = 20_000L

private sealed interface ArPhase {
    data object Starting : ArPhase
    data object Running : ArPhase
}

/** A finding the user can pin, as shown on its chip. */
data class PinChoice(val findingId: String, val label: String, val color: Color)

/**
 * Owns the ARCore session and its GL view across the screen's pause and resume. ARCore wants the
 * session resumed before the view and paused after it.
 */
private class ArSessionHolder(private val flow: CaptureFlow) {
    var session: Session? = null
    var renderer: ArCaptureRenderer? = null
    var view: GLSurfaceView? = null
    private var installRequested = false

    /** Returns null while it waits for an install prompt, or the fallback reason (with detail) if AR cannot start. */
    fun resume(activity: Activity): Pair<ArFallback, String?>? {
        if (session == null) {
            when (ArSupport.requestInstall(activity, userRequested = !installRequested)) {
                ArInstall.REQUESTED -> {
                    installRequested = true
                    return null
                }
                ArInstall.INSTALLED -> Unit
                ArInstall.DECLINED -> return ArFallback.DECLINED to null
                ArInstall.UNSUPPORTED -> return ArFallback.UNSUPPORTED to null
                ArInstall.FAILED -> return ArFallback.FAILED to "install"
            }
            session = try {
                val s = Session(activity)
                try {
                    s.configure(
                        Config(s).apply {
                            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                            focusMode = Config.FocusMode.AUTO
                            lightEstimationMode = Config.LightEstimationMode.DISABLED
                            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                        },
                    )
                } catch (e: Exception) {
                    // A half-configured session still holds the camera; close it before falling back.
                    s.close()
                    throw e
                }
                s
            } catch (e: Exception) {
                Log.w(LOG_TAG, "ARCore session not created", e)
                return ArFallback.FAILED to e.javaClass.simpleName
            }
            renderer = ArCaptureRenderer(session!!, flow) { ContextCompat.getDisplayOrDefault(activity).rotation }
        }
        try {
            session!!.resume()
        } catch (e: CameraNotAvailableException) {
            Log.w(LOG_TAG, "ARCore camera not available", e)
            return ArFallback.FAILED to "camera"
        } catch (e: Exception) {
            // resume() can also throw IllegalStateException or SecurityException; never crash the app.
            Log.w(LOG_TAG, "ARCore session did not resume", e)
            return ArFallback.FAILED to e.javaClass.simpleName
        }
        view?.onResume()
        return null
    }

    fun pause() {
        view?.onPause()
        session?.pause()
    }

    fun close() {
        pause()
        session?.close()
        session = null
    }
}

@Composable
fun ArCaptureScreen(
    findings: List<PinChoice>,
    onSaved: (RoomGeometry) -> Unit,
    onFallback: (ArFallback, String?) -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.room3d_camera_permission), style = MaterialTheme.typography.bodyLarge)
            BigButton(stringResource(R.string.room3d_grant), { launcher.launch(Manifest.permission.CAMERA) })
        }
        return
    }
    ArCaptureContent(findings, onSaved, onFallback)
}

// Taps on the camera view place points in 3D; the step buttons are the accessible controls.
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun ArCaptureContent(
    findings: List<PinChoice>,
    onSaved: (RoomGeometry) -> Unit,
    onFallback: (ArFallback, String?) -> Unit,
) {
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val flow = remember { CaptureFlow() }
    val holder = remember { ArSessionHolder(flow) }
    var phase by remember { mutableStateOf<ArPhase>(ArPhase.Starting) }

    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val act = activity ?: return@LifecycleEventObserver onFallback(ArFallback.FAILED, "activity")
                    val failure = holder.resume(act)
                    when {
                        failure != null -> onFallback(failure.first, failure.second)
                        holder.session != null -> phase = ArPhase.Running
                    }
                }
                Lifecycle.Event.ON_PAUSE -> holder.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.close()
        }
    }

    // If AR has not started after 20 s on screen (an install that cannot finish offline, a stuck
    // camera), fall back to typed sizes instead of spinning forever. Time in the Play Store does not count.
    LaunchedEffect(phase, lifecycleOwner) {
        if (phase != ArPhase.Starting) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(START_TIMEOUT_MS)
            if (phase == ArPhase.Starting) onFallback(ArFallback.FAILED, "timeout")
        }
    }

    val state by flow.state.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (phase == ArPhase.Running) {
            val renderer = holder.renderer
            if (renderer != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        GLSurfaceView(ctx).apply {
                            preserveEGLContextOnPause = true
                            setEGLContextClientVersion(2)
                            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                            setRenderer(renderer)
                            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                            val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
                                override fun onDown(e: MotionEvent) = true
                                override fun onSingleTapUp(e: MotionEvent): Boolean {
                                    renderer.onTap(e.x, e.y)
                                    return true
                                }
                            })
                            setOnTouchListener { _, e -> detector.onTouchEvent(e) }
                            holder.view = this
                        }
                    },
                )
            }
        } else {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }

        // Instructions and status, top.
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(12.dp)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val instruction = when (state.step) {
                CaptureStep.FLOOR -> R.string.room3d_step_floor
                CaptureStep.CEILING -> R.string.room3d_step_ceiling
                CaptureStep.PINS -> R.string.room3d_step_pins
            }
            Text(stringResource(instruction), color = Color.White, style = MaterialTheme.typography.bodyLarge)
            if (!state.tracking && phase == ArPhase.Running) {
                Text(stringResource(R.string.room3d_tracking_lost), color = Color(0xFFFFC107), style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                stringResource(R.string.room3d_status, state.planeCount, state.worldCorners.size),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall,
            )
            state.geometry?.takeIf { state.ceilingSet }?.let {
                Text(stringResource(R.string.room3d_ceiling_value, metres(it.ceilingHeight)), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            if (state.step == CaptureStep.PINS) {
                state.lastPinWall?.let { Text(stringResource(R.string.room3d_pin_placed, it + 1), color = Color.White, style = MaterialTheme.typography.bodyMedium) }
            }
            state.message?.let { Text(stringResource(messageRes(it)), color = Color(0xFFFF8A80), style = MaterialTheme.typography.bodyMedium) }
        }

        // Step controls, bottom.
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state.step) {
                CaptureStep.FLOOR -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton(stringResource(R.string.room3d_undo), flow::undoCorner, Modifier.weight(1f), primary = false, enabled = state.worldCorners.isNotEmpty())
                    BigButton(stringResource(R.string.room3d_close_room), flow::closeRoom, Modifier.weight(1f), enabled = state.worldCorners.size >= 3)
                }
                CaptureStep.CEILING -> {
                    var typed by remember { mutableStateOf("") }
                    val apply = { ManualSize.parse(typed)?.let { flow.typeCeiling(it) } }
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.room3d_ceiling_field)) },
                        supportingText = { Text(stringResource(R.string.room3d_height_range)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { apply() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    BigButton(stringResource(R.string.room3d_next), {
                        if (typed.isNotBlank()) apply()
                        flow.toPins()
                    })
                }
                CaptureStep.PINS -> {
                    if (findings.isEmpty()) {
                        Text(stringResource(R.string.room3d_no_findings), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                            items(findings, key = { it.findingId }) { f ->
                                val pinned = state.geometry?.pins?.any { it.findingId == f.findingId } == true
                                FilterChip(
                                    selected = state.selectedFindingId == f.findingId,
                                    onClick = { flow.selectFinding(f.findingId) },
                                    label = { Text(if (pinned) "${f.label} ✓" else f.label) },
                                    modifier = Modifier.heightIn(min = 56.dp),
                                )
                            }
                        }
                    }
                    BigButton(stringResource(R.string.room3d_save), { state.geometry?.let(onSaved) })
                }
            }
            Text(stringResource(R.string.room3d_ar_notice), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun messageRes(m: CaptureMessage): Int = when (m) {
    CaptureMessage.NO_FLOOR_HIT -> R.string.room3d_no_floor_hit
    CaptureMessage.NO_WALL_HIT -> R.string.room3d_no_wall_hit
    CaptureMessage.TOO_FEW -> R.string.room3d_problem_few
    CaptureMessage.CROSSING -> R.string.room3d_problem_cross
    CaptureMessage.TOO_SMALL -> R.string.room3d_problem_small
    CaptureMessage.TOO_LARGE -> R.string.room3d_problem_large
    CaptureMessage.CEILING_RANGE -> R.string.room3d_problem_ceiling
}

/** Metres with two decimals, always with a dot, as the report writes them. */
internal fun metres(v: Double): String = String.format(Locale.US, "%.2f", v)
