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
import com.gharparakh.vision.ExposureFilter
import com.gharparakh.vision.SceneSummary
import com.gharparakh.vision.SurfaceFilter
import com.gharparakh.vision.SurfaceMask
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
    /** Items in view (walls, sink, door ...), from the scene models; empty when they are missing. */
    val scene: SceneSummary = SceneSummary.EMPTY,
    /** Time of the last scene-model pass (segmenter + detector), ms. */
    val sceneMs: Double? = null,
)

/** Settings the screen or the thermal governor may change while running. */
class VisionSettings {
    @Volatile var live: Boolean = true
    /** In still mode, set to analyse the next frame once. */
    @Volatile var analyseOnce: Boolean = false
    /** Minimum time between analysed frames (the thermal back-off raises it). */
    @Volatile var minIntervalMs: Long = 0
    @Volatile var crackThreshold: Float = 0.6f
    /** Model damp probability for a "possible damp" tile. UNVERIFIED: the model saw only drawn stains. */
    @Volatile var dampThreshold: Float = 0.7f
    /** Frames with a Laplacian variance below this are skipped. UNVERIFIED: tune on the iQOO Z10. */
    @Volatile var blurThreshold: Double = 40.0
    @Volatile var dampEnabled: Boolean = true
    /** How often the scene models run; their result is reused in between. */
    @Volatile var sceneIntervalMs: Long = 1000
    @Volatile var sceneEnabled: Boolean = true
}

/**
 * CameraX analyzer for VisionInspect (ARCHITECTURE.md 5.3). Runs on the single analysis executor
 * with STRATEGY_KEEP_ONLY_LATEST, so a slow frame never queues more work. Per frame: upright
 * bitmap, blur check, surface classifier (ok / crack / damp) over a tile grid, temporal smoothing.
 * Damp tiles are shown as "possible damp", never as a diagnosis. Without a model file, or with
 * an older crack-only model, it runs the damp heuristic instead and reports what it used.
 */
class VisionAnalyzer(
    private val classifier: CrackClassifier?,
    private val settings: VisionSettings,
    private val segmenter: SurfaceSegmenter? = null,
    private val detector: HouseholdDetector? = null,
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
    private val sceneLatency = LatencyTracker("scene-models")
    /**
     * The scene models are slower than the defect model, so they run on their own thread on a
     * copy of the frame, and each defect frame uses the latest finished result.
     */
    private val sceneExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "vision-scene") }
    private val sceneBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastScene = 0L
    @Volatile private var sceneMs: Double? = null
    @Volatile private var mask: SurfaceMask? = null
    @Volatile private var scene = SceneSummary.EMPTY

    /** When true the next analysed upright bitmap is passed to onFrame (for saving the overlay). */
    @Volatile var wantBitmap = false

    override fun analyze(image: ImageProxy) {
        image.use { proxy ->
            val now = SystemClock.elapsedRealtime()
            val once = settings.analyseOnce
            if (!settings.live && !once) return
            if (now - lastRun < settings.minIntervalMs && !once) return
            settings.analyseOnce = false
            // After a pause or a long back-off interval, the smoother's history shows another
            // view: start it again so old boxes are not carried into this frame.
            if (now - lastRun > STALE_AFTER_MS) smoother.reset()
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
            if (!skipped && settings.sceneEnabled && (segmenter != null || detector != null) &&
                (now - lastScene >= settings.sceneIntervalMs || once) && sceneBusy.compareAndSet(false, true)) {
                lastScene = now
                val copy = Bitmap.createScaledBitmap(upright, SurfaceSegmenter.SIZE, SurfaceSegmenter.SIZE, true)
                sceneExecutor.execute {
                    try {
                        sceneLatency.measure {
                            val m = segmenter?.segment(copy)
                            scene = SceneSummary.of(m, detector?.detect(copy).orEmpty())
                            mask = m
                        }
                        sceneMs = sceneLatency.lastMs
                    } catch (e: Throwable) {
                        android.util.Log.w(com.gharparakh.telemetry.LOG_TAG, "scene models failed", e)
                    } finally {
                        copy.recycle()
                        sceneBusy.set(false)
                    }
                }
            }
            val surfaces = if (settings.sceneEnabled) mask else null
            if (!skipped) {
                if (classifier != null) {
                    val tiles = grid.tiles(upright.width, upright.height)
                    val all = modelLatency.measure {
                        Array(tiles.size) { i ->
                            val t = tiles[i]
                            val crop = Bitmap.createBitmap(upright, t.x, t.y, t.size, t.size)
                            classifier.scores(crop).also { crop.recycle() }
                        }
                    }
                    modelMs = modelLatency.lastMs
                    // Furniture, appliances and windows get no defect score (SurfaceFilter).
                    // Blown-out tiles (windows, lamps) cannot be judged either (ExposureFilter).
                    val crack = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, FloatArray(all.size) { all[it].crack }, surfaces), img)
                    busy = TileMerger.isBusyTexture(crack, settings.crackThreshold)
                    raw += TileMerger.merge(tiles, crack, settings.crackThreshold, DefectClass.CRACK, modelLabel)
                    if (settings.dampEnabled && classifier.hasDamp) {
                        val wet = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, FloatArray(all.size) { all[it].damp }, surfaces), img)
                        raw += TileMerger.merge(tiles, wet, settings.dampThreshold, DefectClass.POSSIBLE_DAMP, modelLabel, dropBusy = false)
                    }
                }
                // The heuristic is the fallback when no model scores damp (rule 4).
                if (settings.dampEnabled && classifier?.hasDamp != true) raw += damp.detect(img)
            }
            val shown = smoother.update(SurfaceFilter.label(raw, surfaces))

            val fps = fpsCounter.tick(now)
            val frame = VisionFrame(
                detections = if (once && !settings.live) SurfaceFilter.label(raw, surfaces) else shown,
                frameWidth = upright.width, frameHeight = upright.height,
                blurScore = blur, meanLuma = luma, skippedBlur = skipped, busyTexture = busy,
                modelMs = modelMs, modelAvgMs = modelMs?.let { modelLatency.averageMs }, totalMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6,
                fps = fps.toDouble(),
                backend = classifier?.backend?.name ?: "none", modelLabel = modelLabel,
                scene = if (settings.sceneEnabled) scene else SceneSummary.EMPTY,
                sceneMs = sceneMs,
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

    private companion object {
        const val STALE_AFTER_MS = 1500L
    }

    /**
     * Stops the scene thread. [afterScene] runs on it once any in-flight pass is done, so the
     * caller can close the scene models there without racing that pass.
     */
    fun shutdownScene(afterScene: () -> Unit) {
        sceneExecutor.execute(afterScene)
        sceneExecutor.shutdown()
    }

    private fun uprightBitmap(proxy: ImageProxy): Bitmap {
        val bmp = proxy.toBitmap()
        val rot = proxy.imageInfo.rotationDegrees
        if (rot == 0) return bmp
        val m = Matrix().apply { postRotate(rot.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { bmp.recycle() }
    }
}
