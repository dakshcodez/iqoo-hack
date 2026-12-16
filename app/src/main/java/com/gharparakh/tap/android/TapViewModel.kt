package com.gharparakh.tap.android

import android.Manifest
import android.app.Application
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gharparakh.tap.OnsetConfig
import com.gharparakh.tap.TapEvent
import com.gharparakh.tap.TapPipeline
import com.gharparakh.tap.TapResult
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Spectrogram
import com.gharparakh.tap.dsp.Wav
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
    val lastTap: TapResult? = null,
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
)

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
        fun save(result: TapResult, event: TapEvent, wavBytes: ByteArray)
    }

    var findingSink: TapFindingSink = TapFindingSink { r, e, _ ->
        Log.i("GharParakh", "tap finding (no sink wired): ${r.verdict} p=${r.pHollow} model=${e.modelName}/${e.modelVersion}")
    }

    private val _state = MutableStateFlow(TapUiState())
    val state: StateFlow<TapUiState> = _state.asStateFlow()
    val spectrogram = SpectrogramHistory()

    private val haptics = TapHaptics(app)
    private var capture: AudioCapture? = null
    private var pipeline: TapPipeline? = null
    private var spec: Spectrogram? = null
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
        blocks = ch
        val cap = AudioCapture(getApplication(), onBlock = { buf, n ->
            // Drop blocks rather than block the audio thread if processing falls behind.
            ch.trySend(buf.copyOf(n))
        })
        val info = try {
            cap.start()
        } catch (e: Exception) {
            _state.update { it.copy(error = e.message ?: "microphone unavailable") }
            return
        }
        capture = cap
        sampleRate = info.sampleRate
        samplesSeen = 0
        pipeline = TapPipeline(classifier, OnsetConfig(sampleRate = info.sampleRate))
        spec = Spectrogram(info.sampleRate, bins = spectrogram.bins)
        _state.update {
            it.copy(running = true, capture = info, modelName = classifier.modelName, modelVersion = classifier.modelVersion, error = null)
        }
        viewModelScope.launch(Dispatchers.Default) {
            for (block in ch) process(block)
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
        _state.update { it.copy(spot = null) }
    }

    fun startCollecting(labels: CollectLabels) {
        val c = collector ?: TapCollector(getApplication()).also { collector = it }
        _state.update { it.copy(collecting = labels, collected = c.count, collectDir = c.sessionDir.absolutePath) }
    }

    fun stopCollecting() = _state.update { it.copy(collecting = null) }

    /** Saves the current spot result (median of the recent taps) with the last tap's audio as evidence. */
    fun saveFinding(): Boolean {
        val event = lastEvent ?: return false
        val result = _state.value.spot ?: event.tap
        val wav = Wav.toBytes(PcmAudio(event.window.sampleRate, event.window.samples))
        findingSink.save(result, event, wav)
        return true
    }

    private fun process(block: FloatArray) {
        val p = pipeline ?: return
        val s = spec ?: return
        s.process(block).forEach { spectrogram.push(it) }
        val events = p.process(block)
        samplesSeen += block.size
        val det = p.segmenter.detector
        var latest: TapEvent? = null
        for (e in events) {
            spectrogram.markTap()
            haptics.onTapDetected()
            haptics.onResult(e.spot.verdict)
            latest = e
            _state.value.collecting?.takeIf { it.isValid() }?.let { labels ->
                runCatching { collector?.save(e, labels) }.onFailure { Log.w("GharParakh", "tap save failed", it) }
            }
        }
        _state.update { st ->
            var next = st.copy(
                levelDbfs = det.lastFrameDbfs,
                noiseFloorDbfs = det.noiseFloorDbfs,
                spectrogramVersion = spectrogram.written,
            )
            if (latest != null) {
                lastEvent = latest
                next = next.copy(
                    lastTap = latest.tap,
                    spot = latest.spot,
                    tapsThisSession = st.tapsThisSession + events.size,
                    processingMs = latest.processingMs,
                    onsetToResultMs = (samplesSeen - latest.window.onsetIndex) * 1000.0 / sampleRate + latest.processingMs,
                    collected = collector?.count ?: st.collected,
                )
            }
            next
        }
    }

    override fun onCleared() {
        stop()
    }
}
