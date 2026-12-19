package com.gharparakh.tap.android

import android.Manifest
import android.app.Application
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gharparakh.tap.OnsetConfig
import com.gharparakh.tap.TapEvent
import com.gharparakh.tap.TapKnockGate
import com.gharparakh.tap.TapPipeline
import com.gharparakh.tap.TapResult
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Spectrogram
import com.gharparakh.tap.dsp.Wav
import com.gharparakh.App
import com.gharparakh.data.TapLabel
import com.gharparakh.data.TapSample
import com.gharparakh.tap.TapFeatures
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.LatencyTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Scrolling spectrogram history shared with the Canvas; [version] changes when columns arrive. */
class SpectrogramHistory(val columns: Int = 240, val bins: Int = 64) {
    val data = Array(columns) { FloatArray(bins) { -120f } }
    /** Index of the newest column. */
    var head = 0
        private set
    /** Columns that contain a tap onset, by absolute column number. */
    val tapMarks = ArrayDeque<Long>()
    var written = 0L
        private set

    @Synchronized
    fun push(col: FloatArray) {
        head = (head + 1) % columns
        col.copyInto(data[head])
        written++
    }

    @Synchronized
    fun markTap() {
        tapMarks.addLast(written)
        while (tapMarks.isNotEmpty() && tapMarks.first() < written - columns) tapMarks.removeFirst()
    }
}

data class TapUiState(
    val running: Boolean = false,
    val capture: CaptureInfo? = null,
    val levelDbfs: Double = Double.NEGATIVE_INFINITY,
    val noiseFloorDbfs: Double = Double.NEGATIVE_INFINITY,
    /** The background is loud in bursts (see [NOISY_SPREAD_DB]): knocks may be missed or miscounted. */
    val noisyRoom: Boolean = false,
    val lastTap: TapResult? = null,
    /** The last tap clipped the microphone and was not counted. */
    val lastClipped: Boolean = false,
    /** The last sound rose too slowly to be a knock (handling noise?) and was not counted. */
    val lastNotKnock: Boolean = false,
    val lastTooQuiet: Boolean = false,
    val spot: TapResult? = null,
    val tapsThisSession: Int = 0,
    val modelName: String = "",
    val modelVersion: String = "",
    /** Feature extraction + classification time of the last tap, measured on this phone. */
    val processingMs: Double? = null,
    /** Time from the onset sample to the result being ready (includes the 200 ms window). */
    val onsetToResultMs: Double? = null,
    val spectrogramVersion: Long = 0,
    val collecting: CollectLabels? = null,
    val collected: Int = 0,
    val collectDir: String? = null,
    val error: String? = null,
    /** True while Android silences our recording (another app holds the mic) or it returns only zeros. */
    val micSilenced: Boolean = false,
    val saving: Boolean = false,
    /** Result of the last save; cleared when a new tap arrives or a new spot starts. */
    val saveOutcome: SaveOutcome? = null,
)

/**
 * The busy level sits this many dB over the noise floor in a noisy-in-bursts room. On synthetic
 * noise (ml/tap/synth_physics.py) a fan or traffic gave 1 to 3 dB and speech-like babble 7 to 41,
 * median 11 to 13. UNVERIFIED on a real room.
 */
const val NOISY_SPREAD_DB = 6.0

/** See [OnsetConfig.startupHoldMs]: no tap is reported in the first second of live audio. */
const val STARTUP_HOLD_MS = 1_000.0

/**
 * Onsets this long after a vibration are dropped: the hollow pattern lasts 160 ms, and blocks
 * still queued from before the buzz add up to about 80 ms. UNVERIFIED beyond the 60 s silence check.
 */
const val HAPTIC_MUTE_MS = 400.0

/** What happened to a save. SIGNED: the inspection is already signed and cannot take findings. */
enum class SaveOutcome { SAVED, SIGNED, FAILED }

/**
 * Tap mode screen logic. Audio blocks are copied off the capture thread into a channel and
 * processed on one coroutine on Dispatchers.Default (spectrogram, onset, features, classifier),
 * so the pipeline is only ever touched from one thread.
 *
 * Saving a tap as a finding goes through [findingSink], which the app wires to the shared
 * FindingRepository (owned by the data layer). Until it is wired, saves are logged only.
 */
class TapViewModel(app: Application) : AndroidViewModel(app) {
    fun interface TapFindingSink {
        suspend fun save(result: TapResult, event: TapEvent, wavBytes: ByteArray): SaveOutcome
    }

    var findingSink: TapFindingSink = TapFindingSink { r, _, _ ->
        Log.w(LOG_TAG, "tap finding not saved, no sink wired: ${r.verdict}")
        SaveOutcome.FAILED
    }

    /** Time to run one audio block through spectrogram, onset, features and classifier. */
    private val blockLatency = LatencyTracker("tap-block")

    private val _state = MutableStateFlow(TapUiState())
    val state: StateFlow<TapUiState> = _state.asStateFlow()
    val spectrogram = SpectrogramHistory()

    private val haptics = TapHaptics(app)
    private var capture: AudioCapture? = null
    private var pipeline: TapPipeline? = null
    private var collector: TapCollector? = null
    private var lastEvent: TapEvent? = null
    private var blocks: Channel<FloatArray>? = null
    private var samplesSeen = 0L
    private var sampleRate = 48_000

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        if (_state.value.running) return
        val classifier = TapModelStore.load(getApplication())
        val ch = Channel<FloatArray>(capacity = 64)
        val cap = AudioCapture(getApplication(), onSilenced = { silenced ->
            _state.update { it.copy(micSilenced = silenced) }
        }, onBlock = { buf, n ->
            // Drop blocks rather than block the audio thread if processing falls behind.
            ch.trySend(buf.copyOf(n))
        })
        val info = try {
            cap.start()
        } catch (e: Exception) {
            ch.close()
            _state.update { it.copy(error = e.message ?: "microphone unavailable") }
            return
        }
        blocks = ch
        capture = cap
        sampleRate = info.sampleRate
        samplesSeen = 0
        // Each session gets its own pipeline, captured by its own consumer, so blocks still queued
        // from a stopped session can never reach the next session's detector and spot.
        val p = TapPipeline(
            classifier,
            OnsetConfig(sampleRate = info.sampleRate, startupHoldMs = STARTUP_HOLD_MS),
            minPeakDbfs = TapPipeline.LIVE_MIN_PEAK_DBFS,
            minPeakOverFloorDb = TapPipeline.LIVE_MIN_PEAK_OVER_FLOOR_DB,
        )
        val s = Spectrogram(info.sampleRate, bins = spectrogram.bins)
        pipeline = p
        // A restart (for example after the app was in the background) starts a new spot: the old
        // pipeline's taps are gone, so the old spot result must not stay on screen or be saved.
        lastEvent = null
        _state.update {
            it.copy(
                running = true, capture = info, modelName = classifier.modelName, modelVersion = classifier.modelVersion,
                error = null, spot = null, lastTap = null, lastClipped = false, lastNotKnock = false, lastTooQuiet = false, saveOutcome = null,
            )
        }
        viewModelScope.launch(Dispatchers.Default) {
            for (block in ch) process(block, p, s)
        }
    }

    fun stop() {
        capture?.stop()
        capture = null
        blocks?.close()
        blocks = null
        _state.update { it.copy(running = false) }
    }

    fun newSpot() {
        pipeline?.newSpot()
        _state.update { it.copy(spot = null, saveOutcome = null) }
    }

    fun startCollecting(labels: CollectLabels) {
        val c = collector ?: TapCollector(getApplication()).also { collector = it }
        _state.update { it.copy(collecting = labels, collected = c.count, collectDir = c.sessionDir.absolutePath) }
    }

    fun stopCollecting() = _state.update { it.copy(collecting = null) }

    /** Saves the current spot result (median of the recent taps) with the last tap's audio as evidence. */
    fun saveFinding() {
        val event = lastEvent ?: return
        if (_state.value.saving) return
        val result = _state.value.spot ?: event.tap
        _state.update { it.copy(saving = true, saveOutcome = null) }
        viewModelScope.launch {
            val wav = Wav.toBytes(PcmAudio(event.window.sampleRate, event.window.samples))
            val outcome = findingSink.save(result, event, wav)
            _state.update { it.copy(saving = false, saveOutcome = outcome) }
        }
    }

    private fun process(block: FloatArray, p: TapPipeline, s: Spectrogram) {
        val events = blockLatency.measure {
            s.process(block).forEach { spectrogram.push(it) }
            p.process(block)
        }
        samplesSeen += block.size
        val det = p.segmenter.detector
        var latest: TapEvent? = null
        for (e in events) {
            val rejected = e.clipped || e.notKnock
            Log.i(
                LOG_TAG,
                "tap event: at %.0f ms, peak %.1f dBFS, rise %.1f ms, floor %.1f dBFS, clipped=%b notKnock=%b tooQuiet=%b, tap %s %.2f, spot %s".format(
                    e.window.onsetIndex * 1000.0 / sampleRate, TapKnockGate.peakDbfs(e.window.afterOnset()),
                    TapKnockGate.riseMs(e.window.afterOnset(), sampleRate), det.noiseFloorDbfs,
                    e.clipped, e.notKnock, e.tooQuiet, e.tap.verdict, e.tap.confidence, e.spot.verdict,
                ),
            )
            spectrogram.markTap()
            if (!rejected) {
                // Mute the detector while the motor buzzes, plus the capture queue's lag, so the
                // phone's own vibration can never be counted as the next knock.
                p.muteUntil(samplesSeen + (sampleRate * HAPTIC_MUTE_MS / 1000.0).toLong())
                haptics.onTapDetected()
                haptics.onResult(e.spot.verdict)
            }
            latest = e
            // Clipped taps are distorted, so they are kept out of the training data too. Taps the
            // knock gate rejects are still saved: the gate is UNVERIFIED, and ml/tap/dataset.py
            // applies the same gate, so its threshold can be revisited without recording again.
            _state.value.collecting?.takeIf { it.isValid() && !e.clipped }?.let { labels ->
                runCatching { collector?.save(e, labels) }
                    .onSuccess { file -> if (file != null) recordSample(file, e, labels) }
                    .onFailure { Log.w(LOG_TAG, "tap sample not recorded", it) }
            }
        }
        _state.update { st ->
            var next = st.copy(
                levelDbfs = det.lastFrameDbfs,
                noiseFloorDbfs = det.noiseFloorDbfs,
                noisyRoom = det.noiseSpreadDb >= NOISY_SPREAD_DB,
                spectrogramVersion = spectrogram.written,
            )
            if (latest != null) {
                lastEvent = latest
                next = next.copy(
                    lastTap = latest.tap,
                    lastClipped = latest.clipped,
                    lastNotKnock = latest.notKnock,
                    lastTooQuiet = latest.tooQuiet,
                    spot = latest.spot,
                    saveOutcome = null,
                    tapsThisSession = st.tapsThisSession + events.size,
                    processingMs = latest.processingMs,
                    onsetToResultMs = (samplesSeen - latest.window.onsetIndex) * 1000.0 / sampleRate + latest.processingMs,
                    collected = collector?.count ?: st.collected,
                )
            }
            next
        }
    }

    /** Indexes a collected tap in the tap_samples table, next to the WAV and manifest row. */
    private fun recordSample(file: java.io.File, e: TapEvent, labels: CollectLabels) {
        val db = (getApplication<Application>() as App).container.database
        val sample = TapSample(
            id = UUID.randomUUID().toString(),
            label = if (labels.label == "hollow") TapLabel.HOLLOW else TapLabel.SOLID,
            spotId = labels.spot.trim(),
            surface = labels.surface.trim(),
            tool = labels.tool.trim(),
            wavPath = file.absolutePath,
            featuresJson = featuresJson(e, labels),
            createdAt = System.currentTimeMillis(),
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.tapSamples().insert(sample) }.onFailure { Log.w(LOG_TAG, "tap sample row not written", it) }
        }
    }

    private fun featuresJson(e: TapEvent, labels: CollectLabels): String = buildJsonObject {
        put("version", TapFeatures.VERSION)
        put("position", labels.position.trim())
        put("features", buildJsonObject {
            TapFeatures.NAMES.forEachIndexed { i, n -> put(n, e.features.values[i]) }
        })
    }.toString()

    override fun onCleared() {
        stop()
    }
}
