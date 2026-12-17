package com.gharparakh.vision.android

import android.app.Application
import com.gharparakh.App
import com.gharparakh.telemetry.LOG_TAG
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.gharparakh.R
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.Detection
import com.gharparakh.vision.OverlayMapping
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class VisionUiState(
    val frame: VisionFrame? = null,
    val modelAvailable: Boolean = false,
    val live: Boolean = true,
    val torchOn: Boolean = false,
    val capturing: Boolean = false,
    val lastCapture: CaptureResult? = null,
    val saveOutcome: SaveOutcome? = null,
    val error: String? = null,
)

/** What happened to a save. SIGNED: the inspection is already signed and cannot take findings. */
enum class SaveOutcome { SAVED, SIGNED, FAILED }

/** Evidence from one capture: the full-resolution photo (no overlay) and the overlay as its own PNG. */
data class CaptureResult(
    val photo: File,
    val overlay: File,
    val detections: List<Detection>,
    val modelLabel: String,
    val capturedAt: Long,
    /** Items in view when the photo was taken. */
    val scene: com.gharparakh.vision.SceneSummary = com.gharparakh.vision.SceneSummary.EMPTY,
)

/**
 * VisionInspect screen logic: owns the analysis executor, the classifier and the settings the
 * analyzer reads. The camera itself is bound by [VisionScreen] to its lifecycle.
 *
 * Captures go to app-private storage (files/media/) and are handed to [findingSink], which the
 * app wires to the shared FindingRepository; the data layer hashes and stores them.
 */
class VisionViewModel(app: Application) : AndroidViewModel(app) {
    fun interface VisionFindingSink {
        /** Stores the capture as findings. Must copy the files into the media store; the temp files are deleted after. */
        suspend fun save(capture: CaptureResult): SaveOutcome
    }

    var findingSink: VisionFindingSink = VisionFindingSink {
        Log.w(LOG_TAG, "vision capture not saved, no sink wired")
        SaveOutcome.FAILED
    }

    val settings = VisionSettings()
    val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "vision-analysis") }
    private val classifier: CrackClassifier? = CrackClassifier.load((app as App).container.models)
    private val segmenter: SurfaceSegmenter? = SurfaceSegmenter.load((app as App).container.models)
    private val detector: HouseholdDetector? = HouseholdDetector.load(app, (app as App).container.models)

    private val _state = MutableStateFlow(VisionUiState(modelAvailable = classifier != null))
    val state: StateFlow<VisionUiState> = _state.asStateFlow()

    /**
     * Writes the overlay for the capture in progress. Whoever takes it first writes the file: the
     * analysis thread with the matching frame, or the capture callback's fallback. Before, both
     * could write the same file at once, and the finding could read a half-written PNG.
     */
    private val pendingOverlay = AtomicReference<((VisionFrame, Bitmap) -> Unit)?>(null)

    val analyzer = VisionAnalyzer(classifier, settings, segmenter, detector) { frame, bitmap ->
        _state.update { it.copy(frame = frame) }
        if (bitmap != null) {
            try {
                pendingOverlay.getAndSet(null)?.invoke(frame, bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    fun setLive(live: Boolean) {
        settings.live = live
        analyzer.reset()
        _state.update { it.copy(live = live) }
    }

    /** Still mode: analyse the next frame once (the fallback when live inference is too slow). */
    fun analyseNow() { settings.analyseOnce = true }

    fun setTorch(on: Boolean) = _state.update { it.copy(torchOn = on) }

    /** Called by the thermal governor: 0 = full rate. */
    fun setMinFrameInterval(ms: Long) { settings.minIntervalMs = ms }

    fun capture(imageCapture: ImageCapture) {
        if (_state.value.capturing) return
        val app = getApplication<Application>()
        // Temporary: the finding writer copies both files into the media store (hash-named,
        // where the report bundle reads evidence) and then deletes these.
        val dir = File(app.cacheDir, "vision").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val photo = File(dir, "vision_$stamp.jpg")
        val overlayFile = File(dir, "vision_${stamp}_overlay.png")
        _state.update { it.copy(capturing = true, saveOutcome = null, error = null) }

        // Ask the analyzer for its next upright frame so the overlay matches what was on screen.
        val detections = _state.value.frame?.detections.orEmpty()
        val overlayDone = CompletableDeferred<Unit>()
        pendingOverlay.set { frame, bmp ->
            try {
                writeOverlay(overlayFile, bmp.width, bmp.height, frame.detections.ifEmpty { detections })
            } finally {
                overlayDone.complete(Unit)
            }
        }
        analyzer.wantBitmap = true
        if (!settings.live) settings.analyseOnce = true

        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(photo).build(),
            ContextCompat.getMainExecutor(app),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val frame = _state.value.frame
                    val result = CaptureResult(photo, overlayFile, frame?.detections ?: detections, frame?.modelLabel ?: "none", stamp,
                        frame?.scene ?: com.gharparakh.vision.SceneSummary.EMPTY)
                    viewModelScope.launch {
                        withContext(Dispatchers.IO) {
                            if (pendingOverlay.getAndSet(null) != null) {
                                // No analysed frame arrived in time: draw the last boxes on a blank frame.
                                analyzer.wantBitmap = false
                                writeOverlay(overlayFile, frame?.frameWidth ?: 480, frame?.frameHeight ?: 640, detections)
                            } else {
                                withTimeoutOrNull(OVERLAY_WAIT_MS) { overlayDone.await() }
                            }
                        }
                        val outcome = findingSink.save(result)
                        photo.delete()
                        overlayFile.delete()
                        _state.update { it.copy(capturing = false, lastCapture = result, saveOutcome = outcome) }
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    Log.w(LOG_TAG, "capture failed", e)
                    pendingOverlay.set(null)
                    analyzer.wantBitmap = false
                    _state.update { it.copy(capturing = false, error = e.message) }
                }
            },
        )
    }

    private fun writeOverlay(file: File, w: Int, h: Int, dets: List<Detection>) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = w / 120f; isAntiAlias = true }
        val text = Paint().apply { textSize = w / 28f; isAntiAlias = true; color = Color.WHITE; setShadowLayer(4f, 0f, 0f, Color.BLACK) }
        for (d in dets) {
            stroke.color = colorFor(d.cls)
            val l = d.box.left * w; val t = d.box.top * h
            c.drawRect(l, t, d.box.right * w, d.box.bottom * h, stroke)
            c.drawText(labelFor(d), l + 6, t + text.textSize + 4, text)
        }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    /** The same words as the on-screen overlay, from strings.xml, so the saved PNG is in Hindi too. */
    private fun labelFor(d: Detection): String {
        val app = getApplication<Application>()
        val base = app.getString(if (d.cls == DefectClass.CRACK) R.string.vision_label_crack else R.string.vision_label_damp)
        val where = d.surface?.let { " " + app.getString(R.string.vision_on_surface, app.getString(it.nameRes()).lowercase()) }.orEmpty()
        return "$base$where ${OverlayMapping.percent(d.score)}%"
    }

    override fun onCleared() {
        // Close on the analysis thread so an in-flight frame never sees a closed model.
        analysisExecutor.execute {
            classifier?.close()
            // The scene models live on the analyzer's scene thread: close them there.
            analyzer.shutdownScene {
                segmenter?.close()
                detector?.close()
            }
        }
        analysisExecutor.shutdown()
    }

    companion object {
        /** How long a capture waits for the analysis thread to finish the overlay PNG. */
        const val OVERLAY_WAIT_MS = 2000L

        fun colorFor(cls: DefectClass) = when (cls) {
            DefectClass.CRACK -> Color.rgb(255, 82, 82)
            DefectClass.POSSIBLE_DAMP -> Color.rgb(66, 165, 245)
        }
    }
}
