package com.gharparakh.vision.android

import com.gharparakh.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import android.app.Application
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.gharparakh.vision.RoomKind
import com.gharparakh.vision.TiltPrior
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
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.Detection
import com.gharparakh.vision.OverlayMapping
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

    private val _roomKind = MutableStateFlow<RoomKind?>(null)
    /** The room being inspected, for the room checklist and the scene prior. */
    val roomKind: StateFlow<RoomKind?> = _roomKind.asStateFlow()

    fun setRoom(kind: RoomKind?) {
        settings.roomKind = kind
        _roomKind.value = kind
    }

    /** Feeds the camera's tilt to the scene pass (TiltPrior), from the gravity sensor. */
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val gravityListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            settings.cameraDownDeg = TiltPrior.downDegrees(e.values[0], e.values[1], e.values[2])
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val gravitySensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** Only while a camera screen is in front (rememberVisionCamera): no sensor in the background. */
    fun startTilt() {
        if (gravitySensor != null) sensors?.registerListener(gravityListener, gravitySensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stopTilt() {
        sensors?.unregisterListener(gravityListener)
        settings.cameraDownDeg = null
    }
    val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "vision-analysis") }
    private val classifier: CrackClassifier? = CrackClassifier.load((app as App).container.models)
    private val segmenter: SurfaceSegmenter? = SurfaceSegmenter.load((app as App).container.models)
    private val detector: HouseholdDetector? = HouseholdDetector.load(app, (app as App).container.models)

    private val _state = MutableStateFlow(VisionUiState(modelAvailable = classifier != null))
    val state: StateFlow<VisionUiState> = _state.asStateFlow()

    /**
     * Set by [capture]: receives the next analysed frame and its upright bitmap, on the analysis
     * thread. Whoever takes it first owns the overlay file: the analysis thread with a fresh frame,
     * or the capture's timeout fallback. Before, both could write the same PNG at once.
     */
    private val pendingOverlay = AtomicReference<((VisionFrame, Bitmap) -> Unit)?>(null)

    /** True while the thermal governor has paused vision: a frame still in flight is not shown. */
    @Volatile private var paused = false

    val analyzer = VisionAnalyzer(classifier, settings, segmenter, detector) { frame, bitmap ->
        if (!paused) _state.update { it.copy(frame = frame) }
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

    /**
     * Called by the thermal governor: 0 = full rate. A longer interval also slows the scene
     * models, and a pause clears the last frame, so neither the overlay nor the telemetry keeps
     * showing numbers from before the pause.
     */
    fun setMinFrameInterval(ms: Long) {
        settings.minIntervalMs = ms
        settings.sceneIntervalMs = if (ms == 0L) SCENE_INTERVAL_MS else maxOf(2 * SCENE_INTERVAL_MS, ms)
        paused = ms >= com.gharparakh.telemetry.ThermalGovernor.PAUSED_INTERVAL_MS
        if (paused) {
            analyzer.reset()
            _state.update { it.copy(frame = null) }
        }
    }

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

        // Analyse a fresh frame now, whatever the frame interval, and take the detections from
        // it, never from the last frame on screen: after a pause or back-off that frame can show
        // another wall. If no fresh frame arrives in time, the photo is saved with no detections.
        val fresh = CompletableDeferred<VisionFrame>()
        pendingOverlay.set { frame, bmp ->
            try {
                writeOverlay(overlayFile, bmp.width, bmp.height, frame.detections)
            } finally {
                fresh.complete(frame)
            }
        }
        analyzer.wantBitmap = true
        settings.analyseOnce = true

        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(photo).build(),
            ContextCompat.getMainExecutor(app),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    viewModelScope.launch {
                        var frame = withTimeoutOrNull(FRESH_FRAME_TIMEOUT_MS) { fresh.await() }
                        if (frame == null) {
                            if (pendingOverlay.getAndSet(null) != null) {
                                // No frame took the overlay: this fallback owns the file.
                                analyzer.wantBitmap = false
                                Log.w(LOG_TAG, "vision capture: no fresh frame in ${FRESH_FRAME_TIMEOUT_MS} ms, saved without detections")
                                withContext(Dispatchers.IO) { writeOverlay(overlayFile, 480, 640, emptyList()) }
                            } else {
                                // A frame took it just now and is writing the PNG: wait for it to finish.
                                frame = withTimeoutOrNull(OVERLAY_WAIT_MS) { fresh.await() }
                            }
                        }
                        val result = CaptureResult(photo, overlayFile, frame?.detections.orEmpty(), frame?.modelLabel ?: "none", stamp,
                            frame?.scene ?: com.gharparakh.vision.SceneSummary.EMPTY)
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
            c.drawText(localLabel(d), l + 6, t + text.textSize + 4, text)
        }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    /** The overlay label in the app's language, as on screen (the overlay PNG is evidence a reader sees). */
    private fun localLabel(d: Detection): String {
        val res = getApplication<Application>().resources
        val cls = res.getString(labelRes(d.cls))
        val where = d.surface?.let { " " + res.getString(R.string.vision_on_surface, res.getString(it.nameRes()).lowercase()) }.orEmpty()
        return "$cls$where ${OverlayMapping.percent(d.score)}%"
    }

    override fun onCleared() {
        sensors?.unregisterListener(gravityListener)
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
        /** How long a capture waits for a freshly analysed frame (the model takes about 0.2 s on the emulator). */
        const val FRESH_FRAME_TIMEOUT_MS = 3000L
        const val SCENE_INTERVAL_MS = 1000L
        /** How long a capture waits for the analysis thread to finish an overlay PNG it has started. */
        const val OVERLAY_WAIT_MS = 2000L

        fun colorFor(cls: DefectClass): Int = when (cls) {
            DefectClass.CRACK -> Color.rgb(255, 82, 82)
            DefectClass.POSSIBLE_DAMP -> Color.rgb(66, 165, 245)
            DefectClass.POSSIBLE_FLAKING -> Color.rgb(255, 167, 38)
        }
    }
}

/** Overlay and saved-overlay label for each defect class. */
fun labelRes(cls: DefectClass): Int = when (cls) {
    DefectClass.CRACK -> R.string.vision_label_crack
    DefectClass.POSSIBLE_DAMP -> R.string.vision_label_damp
    DefectClass.POSSIBLE_FLAKING -> R.string.vision_label_flaking
}
