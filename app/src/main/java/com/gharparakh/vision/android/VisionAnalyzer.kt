package com.gharparakh.vision.android

import com.gharparakh.telemetry.FpsCounter
import com.gharparakh.telemetry.LatencyTracker
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.gharparakh.vision.ArgbImage
import com.gharparakh.vision.BlurMeter
import com.gharparakh.vision.DampHeuristic
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.Detection
import com.gharparakh.vision.TemporalSmoother
import com.gharparakh.vision.TileGrid
import com.gharparakh.vision.TileMerger

/** One analysed frame, as the overlay and telemetry need it. */
data class VisionFrame(
    /** Smoothed detections to draw. */
    val detections: List<Detection>,
    /** Size of the analysed (upright) frame, to map boxes onto the preview. */
    val frameWidth: Int,
    val frameHeight: Int,
    val blurScore: Double,
    val meanLuma: Double,
    /** True when the frame was skipped as too blurred to analyse. */
    val skippedBlur: Boolean,
    /** True when most tiles scored as cracks, i.e. a busy texture the model cannot judge. */
    val busyTexture: Boolean = false,
    /** Model time for all tiles of this frame, ms. Null when the model did not run. */
    val modelMs: Double?,
    /** Running average of [modelMs] since the screen opened (telemetry LatencyTracker). */
    val modelAvgMs: Double?,
    /** Whole analysis time for this frame, ms. */
    val totalMs: Double,
    /** Analysed frames per second, averaged over the last second. */
    val fps: Double,
    val backend: String,
    val modelLabel: String,
)

/** Settings the screen or the thermal governor may change while running. */
class VisionSettings {
    @Volatile var live: Boolean = true
    /** In still mode, set to analyse the next frame once. */
    @Volatile var analyseOnce: Boolean = false
    /** Minimum time between analysed frames (the thermal back-off raises it). */
    @Volatile var minIntervalMs: Long = 0
    @Volatile var crackThreshold: Float = 0.6f
    /** Frames with a Laplacian variance below this are skipped. UNVERIFIED: tune on the iQOO Z10. */
    @Volatile var blurThreshold: Double = 40.0
    @Volatile var dampEnabled: Boolean = true
}

/**
 * CameraX analyzer for VisionInspect (ARCHITECTURE.md 5.3). Runs on the single analysis executor
 * with STRATEGY_KEEP_ONLY_LATEST, so a slow frame never queues more work. Per frame: upright
 * bitmap, blur check, crack classifier over a tile grid, "possible damp" heuristic, temporal
 * smoothing. Without a model file it still runs the damp heuristic and reports modelLabel "none".
 */
class VisionAnalyzer(
    private val classifier: CrackClassifier?,
    private val settings: VisionSettings,
    private val grid: TileGrid = TileGrid(tilesAcross = 3, overlap = 0.25f),
    private val onFrame: (VisionFrame, Bitmap?) -> Unit,
) : ImageAnalysis.Analyzer {
    private val damp = DampHeuristic()
    private val smoother = TemporalSmoother()
    private var lastRun = 0L
    private val fpsCounter = FpsCounter()
    /** Model time for all tiles of one frame. */
    private val modelLatency = LatencyTracker("crack-model-frame")
    private val modelLabel = classifier?.let { "${it.modelName}/${it.modelVersion}" } ?: "none"

    /** When true the next analysed upright bitmap is passed to onFrame (for saving the overlay). */
    @Volatile var wantBitmap = false

    override fun analyze(image: ImageProxy) {
        image.use { proxy ->
            val now = SystemClock.elapsedRealtime()
            val once = settings.analyseOnce
            if (!settings.live && !once) return
            if (now - lastRun < settings.minIntervalMs && !once) return
            settings.analyseOnce = false
            lastRun = now
            val t0 = SystemClock.elapsedRealtimeNanos()

            val upright = uprightBitmap(proxy)
            val small = Bitmap.createScaledBitmap(upright, upright.width / 4, upright.height / 4, true)
            val px = IntArray(small.width * small.height)
            small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
            val img = ArgbImage(small.width, small.height, px)
            small.recycle()
            val blur = BlurMeter.laplacianVariance(img, stride = 1)
            val luma = BlurMeter.meanLuma(img)

            val raw = mutableListOf<Detection>()
            var busy = false
            var modelMs: Double? = null
            val skipped = blur < settings.blurThreshold
            if (!skipped) {
                if (classifier != null) {
                    val tiles = grid.tiles(upright.width, upright.height)
                    val scores = modelLatency.measure {
                        FloatArray(tiles.size) { i ->
                            val t = tiles[i]
                            val crop = Bitmap.createBitmap(upright, t.x, t.y, t.size, t.size)
                            classifier.classify(crop).also { crop.recycle() }
                        }
                    }
                    modelMs = modelLatency.lastMs
                    busy = TileMerger.isBusyTexture(scores, settings.crackThreshold)
                    raw += TileMerger.merge(tiles, scores, settings.crackThreshold, DefectClass.CRACK, modelLabel)
                }
                if (settings.dampEnabled) raw += damp.detect(img)
            }
            val shown = smoother.update(raw)

            val fps = fpsCounter.tick(now)
            val frame = VisionFrame(
                detections = if (once && !settings.live) raw else shown,
                frameWidth = upright.width, frameHeight = upright.height,
                blurScore = blur, meanLuma = luma, skippedBlur = skipped, busyTexture = busy,
                modelMs = modelMs, modelAvgMs = modelMs?.let { modelLatency.averageMs }, totalMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6,
                fps = fps.toDouble(),
                backend = classifier?.backend?.name ?: "none", modelLabel = modelLabel,
            )
            if (wantBitmap) {
                wantBitmap = false
                onFrame(frame, upright)
            } else {
                onFrame(frame, null)
                upright.recycle()
            }
        }
    }

    fun reset() = smoother.reset()

    private fun uprightBitmap(proxy: ImageProxy): Bitmap {
        val bmp = proxy.toBitmap()
        val rot = proxy.imageInfo.rotationDegrees
        if (rot == 0) return bmp
        val m = Matrix().apply { postRotate(rot.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { bmp.recycle() }
    }
}
