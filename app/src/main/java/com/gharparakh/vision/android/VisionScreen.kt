package com.gharparakh.vision.android

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.SurfaceRequest
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FormatPaint
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.ui.components.ConfidenceBar
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.defectTone
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.OverlayMapping
import com.gharparakh.vision.SceneGate
import kotlin.math.roundToInt

/**
 * VisionInspect screen (ARCHITECTURE.md 5.3): camera preview with the live overlay, capture,
 * live/still switch (still is the fallback when live inference is too slow), torch.
 * Preview and analysis share a 4:3 aspect ratio so overlay boxes line up with the preview.
 */
@Composable
fun VisionPanel(vm: VisionViewModel = viewModel(), modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by vm.state.collectAsStateWithLifecycle()
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    if (!granted) {
        Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.vision_camera_permission))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.vision_grant))
            }
        }
        return
    }

    val cam = rememberVisionCamera(vm)
    val imageCapture = cam.imageCapture

    Column(modifier.fillMaxSize()) {
        VisionViewfinder(cam, state, Modifier.weight(1f).fillMaxWidth())
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.modelAvailable) {
                Text(stringResource(R.string.vision_no_model), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.frame?.let { f -> TopDetection(f) }
            state.frame?.let { f -> SceneRow(f) }
            val room by vm.roomKind.collectAsStateWithLifecycle()
            room?.let { Text(stringResource(it.checklistRes()), style = MaterialTheme.typography.bodySmall) }
            state.frame?.let { f ->
                if (f.meanLuma < 50 && !state.torchOn) Text(stringResource(R.string.vision_low_light), style = MaterialTheme.typography.bodySmall)
                if (f.skippedBlur) Text(stringResource(R.string.vision_blurred), style = MaterialTheme.typography.bodySmall)
                if (f.busyTexture) Text(stringResource(R.string.vision_busy_texture), style = MaterialTheme.typography.bodySmall)
                if (f.dampWholeView) Text(stringResource(R.string.vision_damp_whole_view), style = MaterialTheme.typography.bodySmall)
                surfaceHint(f)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = state.live, onClick = { vm.setLive(true) }, label = { Text(stringResource(R.string.vision_mode_live)) })
                FilterChip(selected = !state.live, onClick = { vm.setLive(false) }, label = { Text(stringResource(R.string.vision_mode_still)) })
                FilterChip(selected = state.torchOn, onClick = { vm.setTorch(!state.torchOn) }, label = { Text(stringResource(R.string.vision_torch)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.live) {
                    OutlinedButton(onClick = vm::analyseNow, Modifier.weight(1f).heightIn(min = 64.dp)) {
                        Text(stringResource(R.string.vision_analyse), fontSize = 18.sp)
                    }
                }
                Button(onClick = { vm.capture(imageCapture) }, enabled = !state.capturing, modifier = Modifier.weight(1f).heightIn(min = 64.dp)) {
                    Text(stringResource(if (state.capturing) R.string.vision_capturing else R.string.vision_capture), fontSize = 18.sp)
                }
            }
            when (state.saveOutcome) {
                SaveOutcome.SAVED -> state.lastCapture?.let {
                    Text(pluralStringResource(R.plurals.vision_captured, it.detections.size, it.detections.size), style = MaterialTheme.typography.bodySmall)
                }
                SaveOutcome.SIGNED -> Text(stringResource(R.string.vision_save_signed), color = MaterialTheme.colorScheme.error)
                SaveOutcome.FAILED -> Text(stringResource(R.string.vision_save_failed), color = MaterialTheme.colorScheme.error)
                null -> Unit
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(R.string.vision_limits), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * The strongest detection in the current frame as a verdict chip with its confidence bar: the same
 * label and score the overlay draws, in a size readable at arm's length.
 */
@Composable
private fun TopDetection(f: VisionFrame) {
    val top = f.detections.maxByOrNull { it.score } ?: return
    val tone = defectTone(top.score)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.vision_in_view), style = MaterialTheme.typography.labelLarge)
            VerdictChip(stringResource(labelRes(top.cls)), tone, icon = top.cls.icon())
        }
        ConfidenceBar(
            top.score,
            stringResource(R.string.confidence_value, OverlayMapping.percent(top.score)),
            tone,
            Modifier.fillMaxWidth(),
        )
    }
}

private fun DefectClass.icon(): ImageVector = when (this) {
    DefectClass.CRACK -> Icons.Outlined.Bolt
    DefectClass.POSSIBLE_DAMP -> Icons.Outlined.WaterDrop
    DefectClass.POSSIBLE_FLAKING -> Icons.Outlined.FormatPaint
}

/** The bound camera: preview surface, capture use case and camera control (for the torch). */
class VisionCamera internal constructor(val imageCapture: ImageCapture) {
    internal var surfaceRequest by mutableStateOf<SurfaceRequest?>(null)
    internal var camera by mutableStateOf<Camera?>(null)
    internal var analysis: ImageAnalysis? = null
    internal var attachAnalyzer: (ImageAnalysis) -> Unit = {}
    private var analysing = true

    /**
     * Detaches the analyzer while vision is paused (thermal back-off), so CameraX stops
     * converting every frame to RGBA, and attaches it again on resume. Main thread.
     */
    fun setAnalysing(on: Boolean) {
        analysing = on
        val a = analysis ?: return
        if (on) attachAnalyzer(a) else a.clearAnalyzer()
    }

    internal fun bound(a: ImageAnalysis) {
        analysis = a
        if (analysing) attachAnalyzer(a)
    }
}

/**
 * Binds preview, analysis (feeding [vm]'s analyzer) and capture to the back camera for as long as
 * the caller is composed, and keeps the torch in step with the view model. Shared by VisionInspect
 * and Live Scan so both run exactly the same pipeline. Needs the CAMERA permission.
 */
@Composable
fun rememberVisionCamera(vm: VisionViewModel): VisionCamera {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by vm.state.collectAsStateWithLifecycle()
    // Crop matches the overlay mapping in DetectionOverlay (centre-cropped 4:3 frame).
    val cam = remember {
        VisionCamera(
            ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
                .build()
        )
    }
    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        providerFuture.addListener({
            provider = providerFuture.get()
            val ratio = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            val preview = Preview.Builder().setResolutionSelector(ratio.build()).build().also { p -> p.setSurfaceProvider { req -> cam.surfaceRequest = req } }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(ResolutionStrategy(android.util.Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            cam.attachAnalyzer = { it.setAnalyzer(vm.analysisExecutor, vm.analyzer) }
            cam.bound(analysis)
            provider?.unbindAll()
            cam.camera = provider?.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis, cam.imageCapture)
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }
    LaunchedEffect(cam.camera, state.torchOn) { cam.camera?.cameraControl?.enableTorch(state.torchOn) }
    LifecycleResumeEffect(vm) {
        vm.startTilt()
        onPauseOrDispose { vm.stopTilt() }
    }
    return cam
}

/** Camera preview with the defect overlay and the fps / model / backend line. */
@Composable
fun VisionViewfinder(cam: VisionCamera, state: VisionUiState, modifier: Modifier = Modifier) {
    // Clip, or boxes near the frame edge are drawn over the controls below the preview.
    Box(modifier.clipToBounds()) {
        cam.surfaceRequest?.let { CameraXViewfinder(surfaceRequest = it, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        DetectionOverlay(state.frame, Modifier.fillMaxSize())
        StatusLine(state, Modifier.align(Alignment.TopStart))
    }
}

/**
 * Says why nothing is being judged, when that is the case: the segmenter has no fresh mask yet,
 * it is not loaded, or no tile is a well-lit wall, floor or ceiling.
 */
private fun surfaceHint(f: VisionFrame): Int? = when {
    f.skippedBlur -> null
    f.surfaceCheck == SceneGate.Mode.WAITING -> R.string.vision_surfaces_waiting
    f.surfaceCheck == SceneGate.Mode.OFF -> R.string.vision_surfaces_off
    f.judgedTiles == 0 -> R.string.vision_nothing_to_judge
    else -> null
}

/** Draws boxes over the centre-cropped preview (OverlayMapping), clipped to the view. */
@Composable
private fun DetectionOverlay(frame: VisionFrame?, modifier: Modifier) {
    val labels = DefectClass.entries.associateWith { stringResource(labelRes(it)) }
    val surfaceNames = com.gharparakh.vision.SceneItem.entries.associateWith { stringResource(it.nameRes()) }
    val onSurface = com.gharparakh.vision.SceneItem.entries.associateWith { stringResource(R.string.vision_on_surface, surfaceNames.getValue(it).lowercase()) }
    val paint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE; textSize = 40f; isAntiAlias = true
            setShadowLayer(6f, 0f, 0f, android.graphics.Color.BLACK)
        }
    }
    Canvas(modifier) {
        val f = frame ?: return@Canvas
        for (d in f.detections) {
            val mapped = OverlayMapping.toView(d.box, f.frameWidth, f.frameHeight, size.width, size.height)
            val r = OverlayMapping.clipToView(mapped, size.width, size.height) ?: continue
            val color = Color(VisionViewModel.colorFor(d.cls))
            drawRect(color, Offset(r.left, r.top), Size(r.width, r.height), style = Stroke(width = 6f))
            val where = d.surface?.let { " " + onSurface.getValue(it) }.orEmpty()
            val label = labels.getValue(d.cls) + where + " ${OverlayMapping.percent(d.score)}%"
            drawContext.canvas.nativeCanvas.drawText(label, r.left + 8, r.top + 44, paint)
        }
    }
}

/**
 * What the scene models see, as chips. Tapping one shows what to check on that item; by default
 * the first fixture (sink, door ...) is selected, since walls and floors are almost always in view.
 */
@Composable
private fun SceneRow(f: VisionFrame) {
    val items = f.scene.items.take(6)
    if (items.isEmpty()) return
    var picked by remember { mutableStateOf<com.gharparakh.vision.SceneItem?>(null) }
    val shown = picked?.takeIf { it in items } ?: items.firstOrNull { !it.structural } ?: items.first()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.vision_seeing), style = MaterialTheme.typography.labelLarge)
        for (it in items) {
            FilterChip(selected = it == shown, onClick = { picked = it }, label = { Text(stringResource(it.nameRes())) })
        }
    }
    Text(stringResource(shown.checkRes()), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun StatusLine(state: VisionUiState, modifier: Modifier) {
    val f = state.frame ?: return
    val model = f.modelMs?.let { stringResource(R.string.vision_model_ms, it, f.modelAvgMs ?: it) } ?: "—"
    val scene = f.sceneMs?.let { " · " + stringResource(R.string.vision_scene_ms, it) }.orEmpty()
    Text(
        stringResource(R.string.vision_status, f.fps.roundToInt(), model, f.backend) + scene,
        color = Color.White, fontSize = 12.sp,
        modifier = modifier.padding(8.dp).background(Color(0x88000000)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
