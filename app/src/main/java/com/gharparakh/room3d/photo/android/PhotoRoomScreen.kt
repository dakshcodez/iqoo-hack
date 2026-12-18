package com.gharparakh.room3d.photo.android

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.GLSurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.App
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.MediaKind
import com.gharparakh.room3d.photo.BuildError
import com.gharparakh.ui.components.CONFIDENT_AT
import com.gharparakh.room3d.photo.PanoDefect
import com.gharparakh.room3d.photo.PanoRoom
import com.gharparakh.room3d.photo.PhotoRoomTaps
import com.gharparakh.room3d.photo.RoomSurface
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.vision.android.CrackClassifier
import com.gharparakh.vision.android.SurfaceSegmenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class PhotoRoomState(
    val photo: Bitmap? = null,
    val notPanorama: Boolean = false,
    val taps: PhotoRoomTaps = PhotoRoomTaps(),
    val room: PanoRoom? = null,
    val error: PhotoRoomProblem? = null,
    /** A bundled sample photo: never a room of this flat, so its defects are never saved. */
    val sample: Boolean = false,
    val saving: Boolean = false,
    val scanning: Boolean = false,
    val progress: Float = 0f,
    val defects: List<PanoDefect> = emptyList(),
    val stats: PanoScanner.Stats? = null,
    val saved: Int? = null,
    val noModel: Boolean = false,
)

/** Why the photo or the taps gave no room, shown as a translated message. [value] is m or m². */
data class PhotoRoomProblem(val kind: Kind, val value: Double = 0.0) {
    enum class Kind { READ, CEILING, OUTSIDE, AREA, TAPS }

    companion object {
        fun of(e: Throwable) = if (e is BuildError) PhotoRoomProblem(
            when (e.kind) {
                BuildError.Kind.CEILING -> Kind.CEILING
                BuildError.Kind.OUTSIDE -> Kind.OUTSIDE
                BuildError.Kind.AREA -> Kind.AREA
            },
            e.value,
        ) else PhotoRoomProblem(Kind.TAPS)
    }
}

class PhotoRoomViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(PhotoRoomState())
    val state = _state.asStateFlow()

    /** The running scan, cancelled when the taps change or a new photo arrives. */
    private var scanJob: Job? = null

    fun load(uri: Uri) = viewModelScope.launch {
        val bmp = withContext(Dispatchers.IO) { decode { getApplication<Application>().contentResolver.openInputStream(uri) } }
        setPhoto(bmp, PhotoRoomTaps(), sample = false)
    }

    fun loadSample(sample: PhotoRoomSample) = viewModelScope.launch {
        val bmp = withContext(Dispatchers.IO) { decode { getApplication<Application>().assets.open(sample.asset) } }
        setPhoto(bmp, sample.taps, sample = true)
    }

    private fun setPhoto(bmp: Bitmap?, taps: PhotoRoomTaps, sample: Boolean) {
        if (bmp == null) { _state.update { it.copy(error = PhotoRoomProblem(PhotoRoomProblem.Kind.READ)) }; return }
        scanJob?.cancel()
        // An equirectangular 360 photo is twice as wide as it is high.
        val ratio = bmp.width.toFloat() / bmp.height
        _state.value = PhotoRoomState(photo = bmp, notPanorama = ratio !in 1.9f..2.1f, taps = taps, sample = sample)
    }

    fun tap(u: Float, v: Float) = _state.update { it.copy(taps = it.taps.tap(u, v), error = null) }
    fun undo() {
        scanJob?.cancel()
        _state.update { it.copy(taps = it.taps.undo(), error = null, room = null, defects = emptyList(), scanning = false, stats = null) }
    }
    fun setRefHeight(m: Double) = _state.update { it.copy(taps = it.taps.copy(refHeightM = m)) }

    fun build() {
        val s = _state.value
        val photo = s.photo ?: return
        val room = s.taps.build().getOrElse { e -> _state.update { it.copy(error = PhotoRoomProblem.of(e)) }; return }
        scanJob?.cancel()
        _state.update { it.copy(room = room, error = null, scanning = true, progress = 0f, defects = emptyList(), saved = null) }
        scanJob = viewModelScope.launch(Dispatchers.Default) {
            val models = (getApplication<Application>() as App).container.models
            val classifier = CrackClassifier.load(models)
            if (classifier == null) { _state.update { it.copy(scanning = false, noModel = true) }; return@launch }
            val segmenter = SurfaceSegmenter.load(models)
            try {
                val (defects, stats) = PanoScanner(classifier, segmenter).scan(photo, room, stop = { !isActive }) { p ->
                    if (isActive) _state.update { it.copy(progress = p) }
                }
                // A scan for taps that were changed since must not draw old pins on the new room.
                ensureActive()
                android.util.Log.i(com.gharparakh.telemetry.LOG_TAG, "photo room: $stats, ${defects.size} defects ${defects.map { "${it.cls} ${"%.2f".format(Locale.ROOT, it.score)} ${it.hit.surface}" }}")
                _state.update { it.copy(scanning = false, defects = defects, stats = stats) }
            } finally {
                classifier.close(); segmenter?.close()
            }
        }
    }

    /**
     * Saves each defect as a finding in the room, marked as found in a 360 photo by the surface
     * model, with the photo as its evidence (hashed like a camera photo). Never for a sample photo
     * or one that is not a 360 photo, and only once.
     */
    fun save(inspectionId: String, roomId: String) {
        val s = _state.value
        val photo = s.photo ?: return
        if (s.sample || s.notPanorama || s.saving || s.saved != null) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val container = (getApplication<Application>() as App).container
            val repo = container.findings
            val jpeg = withContext(Dispatchers.Default) {
                java.io.ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            }
            var added = 0
            for (d in s.defects) {
                val id = UUID.randomUUID().toString()
                val evidence = withContext(Dispatchers.IO) { container.mediaStore.save(inspectionId, id, MediaKind.PHOTO, "jpg", jpeg) }
                val ok = runCatching { repo.add(
                    Finding(
                        id = id, inspectionId = inspectionId, roomId = roomId,
                        type = when (d.cls) { "crack" -> FindingType.CRACK; "damp" -> FindingType.DAMP_PATCH; else -> FindingType.FINISH_DEFECT },
                        source = FindingSource.VISION, confidence = d.score,
                        surfaceLabel = d.hit.surface.name.lowercase(),
                        note = "From a 360 photo (surface model, not a diagnosis), score ${(d.score * 100).toInt()}%, " +
                            "about %.1f m from the camera, %.1f m up (estimated from taps)".format(Locale.ROOT, kotlin.math.hypot(d.hit.x, d.hit.z), d.hit.y),
                        createdAt = System.currentTimeMillis(),
                        modelName = CrackClassifier.INFO.name, modelVersion = CrackClassifier.INFO.version,
                    ),
                    listOf(evidence),
                ) }
                // A signed inspection refuses new findings (IllegalStateException): stop there.
                if (ok.isFailure) { android.util.Log.w(com.gharparakh.telemetry.LOG_TAG, "photo room finding not saved", ok.exceptionOrNull()); break }
                added++
            }
            _state.update { it.copy(saving = false, saved = added) }
        }
    }

    private fun decode(open: () -> java.io.InputStream?): Bitmap? = runCatching {
        // Read the size first so a 12k phone panorama is decoded at most 4096 wide.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 4096) sample *= 2
        open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()

}

/** Bundled CC0 360 photos (Poly Haven) with their taps already placed, so a demo builds in one tap. */
enum class PhotoRoomSample(val asset: String, val label: Int, val taps: PhotoRoomTaps) {
    EN_SUITE("samples/en_suite_360.jpg", R.string.photo_room_sample_en_suite, PhotoRoomTaps.SAMPLE),
    DAMP_BATHROOM("samples/damp_bathroom_360.jpg", R.string.photo_room_sample_damp_bathroom, PhotoRoomTaps.DAMP_BATHROOM),
    OLD_ROOM("samples/old_room_360.jpg", R.string.photo_room_sample_old_room, PhotoRoomTaps.OLD_ROOM),
}

/** Colour per defect class, the same hues as the floor plan pins. */
fun panoDefectColor(cls: String): Color = when (cls) {
    "crack" -> Color(0xFFD32F2F)
    "damp" -> Color(0xFF1976D2)
    else -> Color(0xFF00897B)
}

@Composable
fun PhotoRoomScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val vm: PhotoRoomViewModel = viewModel()
    val s by vm.state.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::load) }
    AppScaffold(stringResource(R.string.photo_room_title), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.photo_room_concept), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Button({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.photo_room_pick))
            }
            Text(stringResource(R.string.photo_room_sample), style = MaterialTheme.typography.labelLarge)
            PhotoRoomSample.entries.forEach { sample ->
                OutlinedButton({ vm.loadSample(sample) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(sample.label)) }
            }
            val photo = s.photo
            if (photo == null) {
                s.error?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error) }
                Text(stringResource(R.string.photo_room_intro), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            if (s.sample) Text(stringResource(R.string.photo_room_sample_not_saved), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.notPanorama) Text(stringResource(R.string.photo_room_not_360), color = MaterialTheme.colorScheme.error)

            val room = s.room
            if (room == null) {
                Text(stepText(s.taps), style = MaterialTheme.typography.titleMedium)
                PanoTapper(photo, s.taps, onTap = vm::tap)
                if (s.taps.step == PhotoRoomTaps.Step.REF_TOP || s.taps.step == PhotoRoomTaps.Step.REF_BOTTOM) {
                    var text by remember { mutableStateOf(s.taps.refHeightM.toString()) }
                    OutlinedTextField(
                        text, { text = it; it.toDoubleOrNull()?.takeIf { m -> m in 0.5..5.0 }?.let(vm::setRefHeight) },
                        label = { Text(stringResource(R.string.photo_room_ref_height)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                    )
                }
                s.error?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(vm::undo, Modifier.weight(1f).heightIn(min = 56.dp)) { Text(stringResource(R.string.photo_room_undo)) }
                    Button(vm::build, Modifier.weight(1f).heightIn(min = 56.dp), enabled = s.taps.canBuild) { Text(stringResource(R.string.photo_room_build)) }
                }
            } else {
                RoomView3D(room, photo, s.defects)
                Facts(room)
                if (s.scanning) {
                    Text(stringResource(R.string.photo_room_scanning))
                    LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth())
                } else if (s.noModel) {
                    Text(stringResource(R.string.photo_room_no_model), color = MaterialTheme.colorScheme.error)
                } else {
                    DefectList(s.defects)
                    s.stats?.let { Text(stringResource(R.string.photo_room_stats, it.judged, it.views, it.ms / 1000.0), style = MaterialTheme.typography.bodySmall) }
                    if (s.defects.isNotEmpty() && s.saved == null && !s.sample && !s.notPanorama) {
                        Button({ vm.save(inspectionId, roomId) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !s.saving) {
                            Text(stringResource(R.string.photo_room_save, s.defects.size))
                        }
                    }
                    s.saved?.let { Text(stringResource(R.string.photo_room_saved, it), color = MaterialTheme.colorScheme.primary) }
                }
                OutlinedButton(vm::undo, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.photo_room_edit_taps)) }
                Text(stringResource(R.string.photo_room_limits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun problemText(p: PhotoRoomProblem): String = when (p.kind) {
    PhotoRoomProblem.Kind.READ -> stringResource(R.string.photo_room_err_read)
    PhotoRoomProblem.Kind.CEILING -> stringResource(R.string.photo_room_err_ceiling, "%.2f".format(Locale.ROOT, p.value))
    PhotoRoomProblem.Kind.OUTSIDE -> stringResource(R.string.photo_room_err_outside)
    PhotoRoomProblem.Kind.AREA -> stringResource(R.string.photo_room_err_area, "%.1f".format(Locale.ROOT, p.value))
    PhotoRoomProblem.Kind.TAPS -> stringResource(R.string.photo_room_err_taps)
}

@Composable
private fun stepText(t: PhotoRoomTaps): String = when (t.step) {
    PhotoRoomTaps.Step.REF_TOP -> stringResource(R.string.photo_room_step_ref_top)
    PhotoRoomTaps.Step.REF_BOTTOM -> stringResource(R.string.photo_room_step_ref_bottom)
    PhotoRoomTaps.Step.WALL_FLOOR -> stringResource(R.string.photo_room_step_wall_floor)
    PhotoRoomTaps.Step.WALL_CEILING -> stringResource(R.string.photo_room_step_wall_ceiling)
    PhotoRoomTaps.Step.CORNERS -> stringResource(R.string.photo_room_step_corners, t.corners.size)
}

/** The 360 photo with pinch zoom and pan; a tap reports the photo point (0..1). Taps so far are marked. */
@Composable
private fun PanoTapper(photo: Bitmap, taps: PhotoRoomTaps, onTap: (Float, Float) -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val image = remember(photo) { photo.asImageBitmap() }
    Box(
        Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    val maxX = size.width * (scale - 1) / 2; val maxY = size.height * (scale - 1) / 2
                    offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    // Undo the zoom and pan (graphicsLayer scales about the centre).
                    val x = (p.x - size.width / 2f - offset.x) / scale + size.width / 2f
                    val y = (p.y - size.height / 2f - offset.y) / scale + size.height / 2f
                    if (x in 0f..size.width.toFloat() && y in 0f..size.height.toFloat()) onTap(x / size.width, y / size.height)
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                val r = 7.dp.toPx() / scale
                fun mark(p: Pair<Float, Float>?, c: Color) = p?.let {
                    drawCircle(c, r, Offset(it.first * size.width, it.second * size.height))
                    drawCircle(Color.White, r, Offset(it.first * size.width, it.second * size.height), style = Stroke(2.dp.toPx() / scale))
                }
                val ref = Color(0xFFE8833A)
                mark(taps.refTop, ref); mark(taps.refBottom, ref)
                if (taps.refTop != null && taps.refBottom != null) drawLine(ref, Offset(taps.refTop.first * size.width, taps.refTop.second * size.height), Offset(taps.refBottom.first * size.width, taps.refBottom.second * size.height), 3.dp.toPx() / scale)
                mark(taps.wallFloor, Color(0xFF00897B)); mark(taps.wallCeiling, Color(0xFF00897B))
                taps.corners.forEachIndexed { i, c ->
                    mark(c, Color(0xFFB4583A))
                    val n = taps.corners.getOrNull(i + 1)
                    if (n != null) drawLine(Color(0xFFB4583A), Offset(c.first * size.width, c.second * size.height), Offset(n.first * size.width, n.second * size.height), 2.dp.toPx() / scale)
                }
            }
        }
    }
}

/** The 3D room with defect pins overlaid; drag to orbit, pinch to zoom, toggle walk mode. */
@Composable
private fun RoomView3D(room: PanoRoom, photo: Bitmap, defects: List<PanoDefect>) {
    val renderer = remember(room, photo) { PanoRoomRenderer(room, photo) }
    var walk by remember { mutableStateOf(false) }
    var frame by remember { mutableStateOf(0L) }
    var glView by remember { mutableStateOf<GLSurfaceView?>(null) }
    // Draw only while the screen is in front: the GL thread and the overlay loop stop in the
    // background instead of heating the phone.
    var resumed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(glView) {
        glView?.onResume()
        resumed = true
        onPauseOrDispose { glView?.onPause(); resumed = false }
    }
    LaunchedEffect(renderer, resumed) { while (resumed) withFrameNanos { frame = it } }
    val numberPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true
        }
    }
    Box(Modifier.fillMaxWidth().height(400.dp).clip(RoundedCornerShape(20.dp))) {
        AndroidView(
            factory = { ctx -> GLSurfaceView(ctx).apply { setEGLContextClientVersion(2); setRenderer(renderer); renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY }.also { glView = it } },
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(
            Modifier.fillMaxSize().pointerInput(renderer) {
                detectTransformGestures { _, pan, zoom, _ ->
                    renderer.yaw -= pan.x / size.width * 3f
                    renderer.pitch = (renderer.pitch + pan.y / size.height * 2f).coerceIn(if (renderer.walk) -0.6f else 0.15f, if (renderer.walk) 2.1f else 1.45f)
                    renderer.distance = (renderer.distance / zoom).coerceIn(1.5f, 20f)
                }
            },
        ) {
            @Suppress("UNUSED_EXPRESSION") frame
            val m = renderer.viewProj
            defects.forEachIndexed { i, d ->
                val x = d.hit.x.toFloat(); val y = d.hit.y.toFloat(); val z = d.hit.z.toFloat()
                val cx = m[0] * x + m[4] * y + m[8] * z + m[12]
                val cy = m[1] * x + m[5] * y + m[9] * z + m[13]
                val cw = m[3] * x + m[7] * y + m[11] * z + m[15]
                if (cw <= 0.01f) return@forEachIndexed
                val sx = (cx / cw + 1) / 2 * size.width
                val sy = (1 - cy / cw) / 2 * size.height
                val c = panoDefectColor(d.cls)
                drawCircle(c.copy(alpha = 0.3f), 16.dp.toPx(), Offset(sx, sy))
                drawCircle(c, 9.dp.toPx(), Offset(sx, sy))
                drawCircle(Color.White, 9.dp.toPx(), Offset(sx, sy), style = Stroke(2.dp.toPx()))
                numberPaint.textSize = 11.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText((i + 1).toString(), sx, sy + 4.dp.toPx(), numberPaint)
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!walk, { walk = false; renderer.walk = false; renderer.pitch = 0.75f }, { Text(stringResource(R.string.photo_room_orbit)) }, Modifier.heightIn(min = 48.dp))
            FilterChip(walk, { walk = true; renderer.walk = true; renderer.pitch = 0.75f }, { Text(stringResource(R.string.photo_room_walk)) }, Modifier.heightIn(min = 48.dp))
        }
    }
}


@Composable
private fun Facts(room: PanoRoom) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        // Estimates from the taps, so "≈" and no more digits than the taps can carry.
        Fact("≈%.1f m".format(Locale.ROOT, room.ceilingHeight), stringResource(R.string.photo_room_fact_ceiling), Modifier.weight(1f))
        Fact("≈%.1f m²".format(Locale.ROOT, room.area), stringResource(R.string.photo_room_fact_area), Modifier.weight(1f))
        Fact("≈%.1f m".format(Locale.ROOT, room.perimeter), stringResource(R.string.photo_room_fact_walls), Modifier.weight(1f))
    }
}

@Composable
private fun Fact(value: String, label: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DefectList(defects: List<PanoDefect>) {
    if (defects.isEmpty()) { Text(stringResource(R.string.photo_room_none)); return }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        defects.forEachIndexed { i, d ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(2.dp).background(panoDefectColor(d.cls), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text((i + 1).toString(), color = Color.White, fontWeight = FontWeight.Bold)
                }
                val what = stringResource(when (d.cls) { "crack" -> R.string.photo_room_cls_crack; "damp" -> R.string.photo_room_cls_damp; else -> R.string.photo_room_cls_flaking })
                val where = stringResource(when (d.hit.surface) { RoomSurface.WALL -> R.string.photo_room_on_wall; RoomSurface.FLOOR -> R.string.photo_room_on_floor; RoomSurface.CEILING -> R.string.photo_room_on_ceiling })
                // Under 70% a score is Uncertain everywhere in the app (DECISIONS.md 2026-12-18).
                val row = if (d.score < CONFIDENT_AT) R.string.photo_room_defect_row_uncertain else R.string.photo_room_defect_row
                Text(stringResource(row, what, where, (d.score * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
