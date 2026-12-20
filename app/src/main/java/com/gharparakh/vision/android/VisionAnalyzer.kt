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
import com.gharparakh.vision.DampEvidence
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.Detection
import com.gharparakh.vision.ExposureFilter
import com.gharparakh.vision.RoomKind
import com.gharparakh.vision.RoomPrior
import com.gharparakh.vision.SceneGate
import com.gharparakh.vision.TiltPrior
import com.gharparakh.vision.SceneObject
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
    /** Most of the view scored damp, so no damp box was drawn: there is no clean wall to compare with. */
    val dampWholeView: Boolean = false,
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
    /** Whether walls, floors and ceilings could be told apart from everything else this frame. */
    val surfaceCheck: SceneGate.Mode = SceneGate.Mode.OFF,
    /** Tiles that were a wall, floor or ceiling and well exposed, out of [totalTiles]. Null when no tiles ran. */
    val judgedTiles: Int? = null,
    val totalTiles: Int = 0,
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
    /** Model probability for a "possible peeling or broken plaster" tile. UNVERIFIED on our phones. */
    @Volatile var flakingThreshold: Float = 0.7f
    /** Frames with a Laplacian variance below this are skipped. UNVERIFIED: tune on the iQOO Z10. */
    @Volatile var blurThreshold: Double = 40.0
    @Volatile var dampEnabled: Boolean = true
    /** How often the scene models run; their result is reused in between. */
    @Volatile var sceneIntervalMs: Long = 1000
    @Volatile var sceneEnabled: Boolean = true
    /** Room being inspected, a prior on which items are plausible (RoomPrior). null: no prior. */
    @Volatile var roomKind: RoomKind? = null
    /** Camera axis angle below the horizon from the gravity sensor (TiltPrior). null: unknown. */
    @Volatile var cameraDownDeg: Float? = null
}

/**
 * CameraX analyzer for VisionInspect (ARCHITECTURE.md 5.3). Runs on the single analysis executor
 * with STRATEGY_KEEP_ONLY_LATEST, so a slow frame never queues more work. Per frame: upright
 * bitmap, blur check, surface classifier (ok / crack / damp / flaking) over a tile grid, temporal smoothing.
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

    /** Mask and summary from one scene pass, with the time of the frame they were computed on. */
    private class SceneResult(val mask: SurfaceMask?, val summary: SceneSummary, val frameTime: Long)
    @Volatile private var sceneResult: SceneResult? = null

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
            val upright = uprightBitmap(proxy)
            var handedOff = false
            try {
                handedOff = analyseUpright(upright, now, once)
            } finally {
                // An exception in a model must not leak the frame bitmap.
                if (!handedOff) upright.recycle()
            }
        }
    }

    /** Analyses one upright frame. Returns true when [upright] was handed to onFrame to keep. */
    private fun analyseUpright(upright: Bitmap, now: Long, once: Boolean): Boolean {
        val t0 = SystemClock.elapsedRealtimeNanos()
        val small = Bitmap.createScaledBitmap(upright, upright.width / 4, upright.height / 4, true)
        val px = IntArray(small.width * small.height)
        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        val img = ArgbImage(small.width, small.height, px)
        small.recycle()
        val blur = BlurMeter.laplacianVariance(img, stride = 1)
        val luma = BlurMeter.meanLuma(img)

        val raw = mutableListOf<Detection>()
        var busy = false
        var wholeDamp = false
        var modelMs: Double? = null
        var judged: Int? = null
        var total = 0
        val skipped = blur < settings.blurThreshold
        val sceneOn = settings.sceneEnabled && (segmenter != null || detector != null)
        if (!skipped && sceneOn && (now - lastScene >= settings.sceneIntervalMs || once)) {
            // Still mode waits for the scene pass, so its single frame is judged with its own mask.
            startScene(upright, now, wait = once && !settings.live)
        }
        val result = if (settings.sceneEnabled) sceneResult else null
        val gate = SceneGate.mode(
            segmenterOn = settings.sceneEnabled && segmenter != null,
            maskAgeMs = result?.takeIf { it.mask != null }?.let { now - it.frameTime },
            sceneIntervalMs = settings.sceneIntervalMs,
        )
        val surfaces = if (gate == SceneGate.Mode.GATED) result?.mask else null
        // WAITING: the segmenter has no fresh mask, so nothing is judged rather than everything.
        if (!skipped && gate != SceneGate.Mode.WAITING) {
            if (classifier != null) {
                val tiles = grid.tiles(upright.width, upright.height)
                total = tiles.size
                val all = modelLatency.measure {
                    Array(tiles.size) { i ->
                        val t = tiles[i]
                        val crop = Bitmap.createBitmap(upright, t.x, t.y, t.size, t.size)
                        try { classifier.scores(crop) } finally { crop.recycle() }
                    }
                }
                modelMs = modelLatency.lastMs
                // Only walls, floors and ceilings are judged (SurfaceFilter; damp only walls and
                // ceilings), and only tiles that are neither too dark nor blown out (ExposureFilter).
                val ones = FloatArray(tiles.size) { 1f }
                val usable = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, ones, surfaces, DefectClass.CRACK), img)
                judged = usable.count { it > 0f }
                val crack = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, FloatArray(all.size) { all[it].crack }, surfaces, DefectClass.CRACK), img)
                busy = TileMerger.isBusyTexture(crack, settings.crackThreshold)
                raw += TileMerger.merge(tiles, crack, settings.crackThreshold, DefectClass.CRACK, modelLabel)
                if (settings.dampEnabled && classifier.hasDamp) {
                    val wet = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, FloatArray(all.size) { all[it].damp }, surfaces, DefectClass.POSSIBLE_DAMP), img)
                    val dampJudged = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, ones, surfaces, DefectClass.POSSIBLE_DAMP), img).count { it > 0f }
                    wholeDamp = TileMerger.isWholeViewDamp(wet, settings.dampThreshold, dampJudged)
                    // A patch must stand out from clean wall around it; a whole view of "damp" is the wall's colour or the light.
                    // ...and must be visibly darker than the wall around it (DampEvidence): a model
                    // score alone marked plain walls as damp on the F34.
                    if (!wholeDamp) {
                        raw += DampEvidence.filter(
                            TileMerger.merge(tiles, wet, settings.dampThreshold, DefectClass.POSSIBLE_DAMP, modelLabel, dropBusy = false),
                            img,
                        )
                    }
                }
                if (classifier.hasFlaking) {
                    val flake = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, FloatArray(all.size) { all[it].flaking }, surfaces, DefectClass.POSSIBLE_FLAKING), img)
                    val flakeJudged = ExposureFilter.gate(tiles, SurfaceFilter.gate(tiles, ones, surfaces, DefectClass.POSSIBLE_FLAKING), img).count { it > 0f }
                    // Same rule as damp: a whole view scoring "flaking" is the wall's texture, not a patch.
                    if (!TileMerger.isWholeViewDamp(flake, settings.flakingThreshold, flakeJudged)) {
                        raw += TileMerger.merge(tiles, flake, settings.flakingThreshold, DefectClass.POSSIBLE_FLAKING, modelLabel, dropBusy = false)
                    }
                }
            }
            // The heuristic is the fallback when no model scores damp (rule 4).
            if (settings.dampEnabled && classifier?.hasDamp != true) raw += SurfaceFilter.keep(damp.detect(img), surfaces)
        }
        val labelled = SurfaceFilter.label(raw, surfaces)
        val shown = smoother.update(labelled)

        val fps = fpsCounter.tick(now)
        val frame = VisionFrame(
            detections = if (once && !settings.live) labelled else shown,
            frameWidth = upright.width, frameHeight = upright.height,
            blurScore = blur, meanLuma = luma, skippedBlur = skipped, busyTexture = busy, dampWholeView = wholeDamp,
            modelMs = modelMs, modelAvgMs = modelMs?.let { modelLatency.averageMs }, totalMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6,
            fps = fps.toDouble(),
            backend = classifier?.backend?.name ?: "none", modelLabel = modelLabel,
            scene = result?.summary ?: SceneSummary.EMPTY,
            sceneMs = sceneMs,
            surfaceCheck = gate, judgedTiles = judged, totalTiles = total,
        )
        return if (wantBitmap) {
            wantBitmap = false
            onFrame(frame, upright)
            true
        } else {
            onFrame(frame, null)
            false
        }
    }

    private var lastSceneLog = 0L

    /** One line every few seconds: what each scene model saw, so a wrong "in view" label can be traced. */
    private fun logScene(mask: SurfaceMask?, raw: List<SceneObject>, summary: SceneSummary, frameTime: Long) {
        if (frameTime - lastSceneLog < SCENE_LOG_EVERY_MS) return
        lastSceneLog = frameTime
        val objs = raw.joinToString { o ->
            val area = (o.box.right - o.box.left) * (o.box.bottom - o.box.top)
            "%s %.2f area %.2f%s".format(o.label, o.score, area, if (o in summary.objects) "" else " (dropped)")
        }
        val seg = mask?.fractions()?.take(6)?.joinToString { (item, f) -> "%s %.0f%%".format(item.name.lowercase(), f * 100) }
        val tilt = settings.cameraDownDeg?.let { "%.0f".format(it) } ?: "?"
        android.util.Log.i(com.gharparakh.telemetry.LOG_TAG, "scene: room ${settings.roomKind} down $tilt deg, detector [$objs] segmenter [${seg ?: "off"}] shown ${summary.items.map { it.name.lowercase() }}")
    }

    /**
     * Runs the scene models on a small copy of [upright] on the scene thread, unless a pass is
     * already running. With [wait] the analysis thread waits for it (still mode only).
     */
    private fun startScene(upright: Bitmap, frameTime: Long, wait: Boolean) {
        if (!sceneBusy.compareAndSet(false, true)) return
        lastScene = frameTime
        val copy = Bitmap.createScaledBitmap(upright, SurfaceSegmenter.SIZE, SurfaceSegmenter.SIZE, true)
        val future = try {
            sceneExecutor.submit {
                try {
                    sceneLatency.measure {
                        // The tilt only names what is in view ("Looks like: floor"). The defect gate
                        // and the saved surface keep the segmenter's own mask: pointing down at the
                        // foot of a wall must not turn the wall into floor and switch damp off there.
                        val m = segmenter?.segment(copy)
                        val named = m?.let { TiltPrior.apply(it, settings.cameraDownDeg) }
                        val raw = detector?.detect(copy).orEmpty()
                        val summary = RoomPrior.apply(SceneSummary.of(named, raw), settings.roomKind)
                        sceneResult = SceneResult(m, summary, frameTime)
                        logScene(named, raw, summary, frameTime)
                    }
                    sceneMs = sceneLatency.lastMs
                } catch (e: Throwable) {
                    android.util.Log.w(com.gharparakh.telemetry.LOG_TAG, "scene models failed", e)
                } finally {
                    copy.recycle()
                    sceneBusy.set(false)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // The screen is closing and the scene thread is shut down.
            copy.recycle()
            sceneBusy.set(false)
            return
        }
        if (wait) {
            try {
                future.get(STILL_SCENE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                android.util.Log.w(com.gharparakh.telemetry.LOG_TAG, "scene pass for still frame did not finish: ${e.message}")
            }
        }
    }

    fun reset() = smoother.reset()

    private companion object {
        const val STALE_AFTER_MS = 1500L
        const val SCENE_LOG_EVERY_MS = 2000L
        /** How long still mode waits for the scene pass. Phone latency UNVERIFIED. */
        const val STILL_SCENE_TIMEOUT_MS = 5000L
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
