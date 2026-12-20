package com.gharparakh.tap.soundsense

import android.Manifest
import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gharparakh.App
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.MediaKind
import com.gharparakh.data.TapLabel
import com.gharparakh.data.TapSample
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.tap.BaselineAnomalyScreener
import com.gharparakh.tap.OnsetConfig
import com.gharparakh.tap.RoomBaselineProfile
import com.gharparakh.tap.RoomTileSummary
import com.gharparakh.tap.TapEvent
import com.gharparakh.tap.TapFeatures
import com.gharparakh.tap.TapPipeline
import com.gharparakh.tap.TapVerdict
import com.gharparakh.tap.ThreeTapTileAggregator
import com.gharparakh.tap.TileMapCodec
import com.gharparakh.tap.TileScreeningVerdict
import com.gharparakh.tap.TileTapHistoryEntry
import com.gharparakh.tap.android.AudioCapture
import com.gharparakh.tap.android.CaptureInfo
import com.gharparakh.tap.android.CollectLabels
import com.gharparakh.tap.android.HAPTIC_MUTE_MS
import com.gharparakh.tap.android.NOISY_SPREAD_DB
import com.gharparakh.tap.android.STARTUP_HOLD_MS
import com.gharparakh.tap.android.SpectrogramHistory
import com.gharparakh.tap.android.TapCollector
import com.gharparakh.tap.android.TapHaptics
import com.gharparakh.tap.android.TapModelStore
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Spectrogram
import com.gharparakh.tap.dsp.Wav
import com.gharparakh.telemetry.LOG_TAG
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class SoundSenseMode { TILE_TAP, DOOR_CHECK, WATER_FLOW }

/** Ring buffer of waveform peak amplitudes for the real-time oscilloscope display. */
class WaveformHistory(val points: Int = 180) {
    val peaks = FloatArray(points)
    var head = 0
        private set
    var version = 0L
        private set

    @Synchronized
    fun pushBlock(samples: FloatArray) {
        var maxAbs = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > maxAbs) maxAbs = a
        }
        head = (head + 1) % points
        peaks[head] = maxAbs.coerceIn(0f, 1f)
        version++
    }
}

/** Descriptive acoustic clip metrics for DoorCheck and WaterFlow (NOT an unvalidated ML claim). */
data class ClipAcousticMetrics(
    val durationSec: Double,
    val peakDbfs: Double,
    val rmsDbfs: Double,
    val crestDb: Double,
    val zeroCrossingsHz: Double,
)

data class SoundSenseUiState(
    val inspectionId: String = "",
    val flatLabel: String = "",
    val signed: Boolean = false,
    val rooms: List<FlatRoom> = emptyList(),
    val activeRoom: FlatRoom? = null,
    val mode: SoundSenseMode = SoundSenseMode.TILE_TAP,
    val listening: Boolean = false,
    val capture: CaptureInfo? = null,
    val micSilenced: Boolean = false,
    val noisyRoom: Boolean = false,
    val levelDbfs: Double = Double.NEGATIVE_INFINITY,
    val noiseFloorDbfs: Double = Double.NEGATIVE_INFINITY,
    val waveVersion: Long = 0,
    val spectrogramVersion: Long = 0,
    // TileTap map state
    val gridRows: Int = 4,
    val gridCols: Int = 4,
    val tileType: String = "Vitrified 600x600",
    val tapPosition: String = "Center",
    val tapForce: String = "Medium",
    val cells: List<TileInspectionCell> = emptyList(),
    val selectedTileId: String? = null,
    val screeningModeLabel: String = "uncalibrated-physics-screening",
    val lastTapWarning: String? = null,
    val lastLatencyMs: Double? = null,
    val exportedToReport: Boolean = false,
    /** An export is running; the button is disabled so a double tap cannot export twice. */
    val exporting: Boolean = false,
    val labelledSampleCount: Int = 0,
    // DoorCheck / WaterFlow guided recording state
    val clipRecording: Boolean = false,
    val clipProgress: Float = 0f,
    val clipWavBytes: ByteArray? = null,
    val clipMetrics: ClipAcousticMetrics? = null,
    val doorFixtureLabel: String = "Main entrance / Room door",
    val doorSmoothOperation: Boolean = true,
    val doorLockConfirmed: Boolean = true,
    val doorAbnormalSound: Boolean = false,
    val doorVisibleDamage: Boolean = false,
    val doorNote: String = "",
    val doorSaved: Boolean = false,
    val waterFixtureLabel: String = "Basin tap & drain",
    val waterCondition: String = "Normal steady flow",
    val waterLeakObserved: Boolean = false,
    val waterNote: String = "",
    val waterUserConfirmed: Boolean = false,
    val waterSaved: Boolean = false,
    val playingTone: Boolean = false,
    val error: String? = null,
) {
    val selectedCell: TileInspectionCell?
        get() = cells.firstOrNull { it.id == selectedTileId } ?: cells.firstOrNull()

    val selectedHistory: List<TileTapHistoryEntry>
        get() = selectedCell?.let { TileMapCodec.decodeHistory(it.historyJson) }.orEmpty()

    val summary: RoomTileSummary
        get() {
            val tested = cells.filter { it.verdict != TileScreeningVerdict.UNTESTED.name }
            return RoomTileSummary(
                totalTiles = cells.size,
                testedTiles = tested.size,
                solidCount = tested.count { it.verdict == TileScreeningVerdict.SOLID_BASELINE.name },
                uncertainCount = tested.count { it.verdict == TileScreeningVerdict.UNCERTAIN.name },
                anomalyCount = tested.count { it.verdict == TileScreeningVerdict.ACOUSTIC_ANOMALY.name },
                baselineCount = cells.count { it.isBaseline },
            )
        }
}

class SoundSenseViewModel(
    app: Application,
    private val inspectionId: String,
    initialRoomId: String,
) : AndroidViewModel(app) {
    private val container = (app as App).container
    private val classifier = TapModelStore.load(app)
    private val haptics = TapHaptics(app)
    private var collector: TapCollector? = null

    val waveform = WaveformHistory()
    val spectrogram = SpectrogramHistory()

    private val _state = MutableStateFlow(
        SoundSenseUiState(
            inspectionId = inspectionId,
            doorFixtureLabel = app.getString(R.string.doorcheck_default_label),
            waterFixtureLabel = app.getString(R.string.waterflow_default_label),
        ),
    )
    val state: StateFlow<SoundSenseUiState> = _state.asStateFlow()

    private val activeRoomId = MutableStateFlow(initialRoomId)
    private val aggregators = HashMap<String, ThreeTapTileAggregator>()
    private val latestEvents = HashMap<String, TapEvent>()

    private var capture: AudioCapture? = null
    private var blocks: Channel<FloatArray>? = null
    private var pipeline: TapPipeline? = null
    private var samplesSeen = 0L
    private var sampleRate = 48_000

    // Guided 4-second clip capture buffer (for DoorCheck & WaterFlow)
    @Volatile private var clipBuffer: FloatArray? = null
    @Volatile private var clipFilled = 0

    init {
        viewModelScope.launch {
            combine(
                container.inspections.observe(inspectionId),
                container.inspections.observeRooms(inspectionId),
                activeRoomId,
            ) { inspection, rooms, roomId ->
                Triple(inspection, rooms, rooms.firstOrNull { it.id == roomId } ?: rooms.firstOrNull())
            }.collect { (inspection, rooms, active) ->
                _state.update {
                    it.copy(
                        flatLabel = inspection?.flatLabel.orEmpty(),
                        signed = inspection?.status == InspectionStatus.SIGNED,
                        rooms = rooms,
                        activeRoom = active,
                    )
                }
                // Only a change of room reloads the grid: rooms and the inspection re-emit on every edit.
                if (active != null && active.id != loadedRoomId) loadRoomGrid(active.id)
            }
        }
    }

    private var loadedRoomId: String? = null

    /** Serialises tile-row writes: tap saves, retests, baseline toggles and exports re-read the row first. */
    private val tileLock = Mutex()

    /** Runs [block] on IO; a failure (for example the inspection was signed meanwhile) is logged and shown, never a crash. */
    private fun launchSafely(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "SoundSense action failed", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName, exporting = false) }
            }
        }
    }

    /** Applies [change] to the stored row of [cellId], not to a copy the screen held. */
    private suspend fun mutateCell(roomId: String, cellId: String, change: (TileInspectionCell) -> TileInspectionCell): TileInspectionCell? =
        tileLock.withLock {
            val current = container.tileMaps.listRoomTiles(roomId).firstOrNull { it.id == cellId } ?: return@withLock null
            change(current).also { container.tileMaps.saveCell(it) }
        }
    private var gridJob: Job? = null

    private fun loadRoomGrid(roomId: String) {
        loadedRoomId = roomId
        gridJob?.cancel()
        gridJob = viewModelScope.launch {
            val st = _state.value
            // A room that already has a grid keeps its own size: only setGridDimensions resizes one,
            // because resizing drops tiles that no longer fit.
            val existing = container.tileMaps.listRoomTiles(roomId)
            if (existing.isEmpty()) {
                runCatching { container.tileMaps.ensureGrid(inspectionId, roomId, st.gridRows, st.gridCols, st.tileType) }
                    .onFailure { if (it is CancellationException) throw it; Log.w(LOG_TAG, "tile grid not created", it) }
            }
            container.tileMaps.observeRoomTiles(roomId).collect { cells ->
                val baseline = buildBaseline(cells)
                val modeLabel = if (baseline != null) {
                    "baseline-comparison (${baseline.tileCount} solid ref)"
                } else {
                    "${classifier.modelName}/${classifier.modelVersion}"
                }
                _state.update { cur ->
                    if (cur.activeRoom?.id != roomId) cur
                    else {
                        val sel = cur.selectedTileId?.takeIf { id -> cells.any { it.id == id } }
                            ?: cells.firstOrNull { it.verdict == TileScreeningVerdict.UNTESTED.name }?.id
                            ?: cells.firstOrNull()?.id
                        cur.copy(
                            cells = cells,
                            selectedTileId = sel,
                            gridRows = cells.firstOrNull()?.gridRows ?: cur.gridRows,
                            gridCols = cells.firstOrNull()?.gridCols ?: cur.gridCols,
                            screeningModeLabel = modeLabel,
                        )
                    }
                }
            }
        }
    }

    fun selectRoom(roomId: String) {
        if (activeRoomId.value == roomId) return
        activeRoomId.value = roomId
        pipeline?.newSpot()
        _state.update { it.copy(selectedTileId = null, exportedToReport = false, doorSaved = false, waterSaved = false) }
    }

    fun setMode(mode: SoundSenseMode) {
        _state.update { it.copy(mode = mode, lastTapWarning = null) }
    }

    fun selectTile(cellId: String) {
        pipeline?.newSpot()
        // Only a tile that still needs taps listens. Opening a finished tile to read it must not let a
        // stray sound start a new set of taps over its saved ones; Retest clears it first.
        val cell = _state.value.cells.firstOrNull { it.id == cellId }
        armedUntilMs = if (cell != null && cell.sampleCount < 3) SystemClock.elapsedRealtime() + TILE_LISTEN_MS else 0L
        _state.update { it.copy(selectedTileId = cellId, lastTapWarning = null, exportedToReport = false) }
    }

    fun setGridDimensions(rows: Int, cols: Int) {
        val room = _state.value.activeRoom ?: return
        if (_state.value.signed) return
        _state.update { it.copy(gridRows = rows, gridCols = cols, exportedToReport = false) }
        launchSafely {
            container.tileMaps.ensureGrid(inspectionId, room.id, rows, cols, _state.value.tileType)
        }
    }

    fun setTileMeta(tileType: String = _state.value.tileType, tapPosition: String = _state.value.tapPosition, tapForce: String = _state.value.tapForce) {
        _state.update { it.copy(tileType = tileType, tapPosition = tapPosition, tapForce = tapForce) }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun startListening() {
        if (_state.value.listening) return
        val ch = Channel<FloatArray>(capacity = 64)
        val cap = AudioCapture(
            getApplication(),
            onSilenced = { silenced -> _state.update { it.copy(micSilenced = silenced) } },
            onBlock = { buf, n -> ch.trySend(buf.copyOf(n)) },
        )
        val info = try {
            cap.start()
        } catch (e: Exception) {
            ch.close()
            _state.update { it.copy(error = e.message ?: getApplication<Application>().getString(R.string.soundsense_err_mic)) }
            return
        }
        blocks = ch
        capture = cap
        sampleRate = info.sampleRate
        samplesSeen = 0
        val p = TapPipeline(
            classifier = classifier,
            onsetConfig = OnsetConfig(sampleRate = info.sampleRate, startupHoldMs = STARTUP_HOLD_MS),
            tapsPerSpot = 3,
            minPeakDbfs = TapPipeline.LIVE_MIN_PEAK_DBFS,
            minPeakOverFloorDb = TapPipeline.LIVE_MIN_PEAK_OVER_FLOOR_DB,
        )
        val spec = Spectrogram(info.sampleRate, bins = spectrogram.bins)
        pipeline = p
        _state.update { it.copy(listening = true, capture = info, error = null) }
        viewModelScope.launch(Dispatchers.Default) {
            for (block in ch) processBlock(block, p, spec)
        }
    }

    fun stopListening() {
        capture?.stop()
        capture = null
        blocks?.close()
        blocks = null
        clipBuffer = null
        _state.update { it.copy(listening = false, clipRecording = false) }
    }

    private fun processBlock(block: FloatArray, p: TapPipeline, spec: Spectrogram) {
        waveform.pushBlock(block)
        spec.process(block).forEach { spectrogram.push(it) }

        // Append to guided clip recorder if active (DoorCheck / WaterFlow)
        val buf = clipBuffer
        if (buf != null) {
            val rem = buf.size - clipFilled
            if (rem > 0) {
                val copyN = minOf(rem, block.size)
                System.arraycopy(block, 0, buf, clipFilled, copyN)
                clipFilled += copyN
                val prog = clipFilled.toFloat() / buf.size
                if (clipFilled >= buf.size) {
                    finishGuidedClip(buf)
                    clipBuffer = null
                } else {
                    _state.update { it.copy(clipProgress = prog) }
                }
            }
        }

        // TileTap impact detection only runs in TILE_TAP mode on draft inspections
        val events = if (_state.value.mode == SoundSenseMode.TILE_TAP && !_state.value.signed) {
            p.process(block)
        } else {
            emptyList()
        }
        samplesSeen += block.size
        val det = p.segmenter.detector

        for (e in events) {
            spectrogram.markTap()
            when {
                e.clipped -> _state.update { it.copy(lastTapWarning = getApplication<Application>().getString(R.string.soundsense_warn_clipped)) }
                e.tooQuiet -> _state.update { it.copy(lastTapWarning = getApplication<Application>().getString(R.string.soundsense_warn_too_quiet)) }
                e.notKnock -> _state.update { it.copy(lastTapWarning = getApplication<Application>().getString(R.string.soundsense_warn_not_knock)) }
                // A knock counts only for a tile the buyer picked in the last few seconds; any other
                // sound while the screen is open (talking, a fan, the phone being moved) is not a tap.
                !tileArmed() -> _state.update { it.copy(lastTapWarning = getApplication<Application>().getString(R.string.soundsense_warn_select_tile)) }
                else -> {
                    p.muteUntil(samplesSeen + (sampleRate * HAPTIC_MUTE_MS / 1000.0).toLong())
                    armedUntilMs = SystemClock.elapsedRealtime() + TILE_LISTEN_MS
                    haptics.onTapDetected()
                    handleValidTileTap(e)
                }
            }
        }

        _state.update {
            it.copy(
                levelDbfs = det.lastFrameDbfs,
                noiseFloorDbfs = det.noiseFloorDbfs,
                // Only warn about bursty room noise when the ambient floor is actually audible (> -60 dBFS);
                // in whisper-quiet rooms (-75 to -85 dBFS), tiny rustles create >6 dB spread falsely.
                noisyRoom = det.noiseFloorDbfs > -60.0 && det.noiseSpreadDb >= NOISY_SPREAD_DB,
                waveVersion = waveform.version,
                spectrogramVersion = spectrogram.written,
            )
        }
    }

    /** Elapsed-realtime deadline until which knocks are recorded on the selected tile. */
    private var armedUntilMs = 0L

    private fun tileArmed(): Boolean =
        _state.value.selectedTileId != null && SystemClock.elapsedRealtime() <= armedUntilMs

    private fun handleValidTileTap(event: TapEvent) {
        val st = _state.value
        val cell = st.selectedCell ?: return
        val baseline = buildBaseline(st.cells.filter { it.id != cell.id || !it.isBaseline })
        val eval = BaselineAnomalyScreener.evaluate(event.features, classifier, baseline)
        val agg = aggregators.getOrPut(cell.id) {
            ThreeTapTileAggregator(3).also { a ->
                // Restore the stored taps (up to 3), so a tap after the screen was recreated adds to them
                val oldHist = TileMapCodec.decodeHistory(cell.historyJson)
                val oldFeat = TileMapCodec.decodeFeatures(cell.featuresJson)
                if (oldHist.size in 1..3 && oldFeat != null) {
                    oldHist.forEach { h -> a.addTap(oldFeat, h.anomalyScore, h.latencyMs, h.timestampMs) }
                }
            }
        }
        val latencyMs = (samplesSeen - event.window.onsetIndex) * 1000.0 / sampleRate + event.processingMs
        val res = agg.addTap(event.features, eval.anomalyScore, latencyMs)
        latestEvents[cell.id] = event

        if (res.verdict == TileScreeningVerdict.ACOUSTIC_ANOMALY && res.sampleCount >= 3) {
            haptics.onResult(TapVerdict.HOLLOW)
        }
        // A finished tile stops listening. The next tile is highlighted, but it records only once the
        // buyer taps it, so sounds while they move to it are not filed under it.
        if (res.sampleCount >= 3) armedUntilMs = 0L

        launchSafely {
            val wavBytes = Wav.toBytes(PcmAudio(event.window.sampleRate, event.window.samples))
            val stored = container.mediaStore.save(inspectionId, cell.id, MediaKind.AUDIO, "wav", wavBytes)
            mutateCell(cell.roomId, cell.id) { current -> current.copy(
                tileType = st.tileType,
                tapPosition = st.tapPosition,
                tapForce = st.tapForce,
                verdict = res.verdict.name,
                anomalyScore = res.anomalyScore,
                confidence = res.confidence,
                sampleCount = res.sampleCount,
                historyJson = TileMapCodec.encodeHistory(res.history),
                featuresJson = TileMapCodec.encodeFeatures(res.medianFeatures),
                audioPath = stored.path,
                audioSha256 = stored.sha256,
            ) }
            _state.update { cur ->
                // Auto-advance once 3 consistent taps complete on this tile
                val nextId = if (res.sampleCount >= 3) {
                    val idx = cur.cells.indexOfFirst { it.id == cell.id }
                    cur.cells.drop(idx + 1).firstOrNull { it.verdict == TileScreeningVerdict.UNTESTED.name }?.id ?: cell.id
                } else {
                    cell.id
                }
                cur.copy(
                    selectedTileId = nextId,
                    screeningModeLabel = eval.mode,
                    lastTapWarning = if (res.inconsistent) getApplication<Application>().getString(R.string.soundsense_warn_inconsistent, cell.tileNumber) else null,
                    lastLatencyMs = latencyMs,
                    exportedToReport = false,
                )
            }
        }
    }

    fun retestSelectedTile() {
        val cell = _state.value.selectedCell ?: return
        if (_state.value.signed) return
        aggregators.remove(cell.id)
        pipeline?.newSpot()
        // Clearing a tile does not start listening: the buyer taps the tile again when ready to knock.
        armedUntilMs = 0L
        launchSafely {
            mutateCell(cell.roomId, cell.id) { current ->
                current.copy(
                    isBaseline = false,
                    verdict = TileScreeningVerdict.UNTESTED.name,
                    anomalyScore = 0.0,
                    confidence = 0.0,
                    sampleCount = 0,
                    historyJson = "[]",
                    featuresJson = null,
                    audioPath = null,
                    audioSha256 = null,
                )
            }
        }
    }

    fun toggleBaselineSelectedTile() {
        val cell = _state.value.selectedCell ?: return
        if (_state.value.signed || cell.sampleCount == 0) return
        val newBaseline = !cell.isBaseline
        launchSafely {
            val toggled = cell.copy(
                isBaseline = newBaseline,
                verdict = if (newBaseline) TileScreeningVerdict.SOLID_BASELINE.name else cell.verdict,
                anomalyScore = if (newBaseline) minOf(cell.anomalyScore, 0.18) else cell.anomalyScore,
                confidence = if (newBaseline) maxOf(cell.confidence, 0.85) else cell.confidence,
            )
            container.tileMaps.saveCell(toggled)
            // Re-score other tested tiles in the room against the updated baseline profile
            val all = container.tileMaps.listRoomTiles(cell.roomId)
            val profile = buildBaseline(all)
            for (other in all) {
                if (other.id == cell.id || other.isBaseline || other.sampleCount == 0) continue
                val feat = TileMapCodec.decodeFeatures(other.featuresJson) ?: continue
                val eval = BaselineAnomalyScreener.evaluate(feat, classifier, profile)
                val verdict = when {
                    eval.anomalyScore >= BaselineAnomalyScreener.ANOMALY_AT -> TileScreeningVerdict.ACOUSTIC_ANOMALY
                    eval.anomalyScore <= BaselineAnomalyScreener.SOLID_AT -> TileScreeningVerdict.SOLID_BASELINE
                    else -> TileScreeningVerdict.UNCERTAIN
                }
                val conf = when (verdict) {
                    TileScreeningVerdict.ACOUSTIC_ANOMALY -> eval.anomalyScore
                    TileScreeningVerdict.SOLID_BASELINE -> 1.0 - eval.anomalyScore
                    else -> 0.0
                }
                container.tileMaps.saveCell(other.copy(verdict = verdict.name, anomalyScore = eval.anomalyScore, confidence = conf))
            }
        }
    }

    /** Records a physical-tile-separated labelled sample into TapCollector + tap_samples DB (Phase 3.1). */
    fun labelSelectedTileSample(isHollow: Boolean) {
        val st = _state.value
        val cell = st.selectedCell ?: return
        val room = st.activeRoom ?: return
        val event = latestEvents[cell.id]
        val feat = event?.features ?: TileMapCodec.decodeFeatures(cell.featuresJson) ?: return
        val physicalSpotId = "${st.flatLabel.ifBlank { "flat" }}-${room.code}-${cell.tileNumber}"
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9-]+"), "-")
        val ambient = when {
            st.noisyRoom -> "noisy"
            st.noiseFloorDbfs > -48.0 -> "moderate"
            else -> "quiet"
        }
        launchSafely {
            val col = collector ?: TapCollector(getApplication()).also { collector = it }
            val labels = CollectLabels(
                label = if (isHollow) "hollow" else "solid",
                spot = physicalSpotId,
                surface = st.tileType,
                tool = "coin",
                position = "${st.tapPosition}-${st.tapForce}",
            )
            val wavFile = if (event != null) {
                runCatching { col.save(event, labels) }.getOrNull()
            } else {
                cell.audioPath?.let { File(getApplication<Application>().filesDir, it) }
            }
            if (wavFile != null) {
                val json = buildJsonObject {
                    put("version", TapFeatures.VERSION)
                    put("tileNumber", cell.tileNumber)
                    put("tapPosition", st.tapPosition)
                    put("tapForce", st.tapForce)
                    put("ambient", ambient)
                    put(
                        "features",
                        buildJsonObject {
                            TapFeatures.NAMES.forEachIndexed { idx, name -> put(name, feat.values[idx]) }
                        },
                    )
                }.toString()
                container.database.tapSamples().insert(
                    TapSample(
                        id = UUID.randomUUID().toString(),
                        label = if (isHollow) TapLabel.HOLLOW else TapLabel.SOLID,
                        spotId = physicalSpotId,
                        surface = st.tileType,
                        tool = "coin",
                        wavPath = wavFile.absolutePath,
                        featuresJson = json,
                        createdAt = System.currentTimeMillis(),
                        tileType = st.tileType,
                        tapPosition = st.tapPosition.lowercase(Locale.US),
                        tapForce = st.tapForce.lowercase(Locale.US),
                        ambientCondition = ambient,
                    ),
                )
                _state.update { it.copy(labelledSampleCount = it.labelledSampleCount + 1) }
            }
        }
    }

    /**
     * Exports the room's Acoustic Tile Integrity Map PNG + anomalous tile WAVs into FindingRepository
     * so they are included in floor plans, timeline, report.json, ReportPdf, and the signed .gpr bundle.
     */
    fun exportTileMapToReport() {
        val st = _state.value
        val room = st.activeRoom ?: return
        if (st.signed || st.summary.testedTiles == 0 || st.exporting) return
        _state.update { it.copy(exporting = true) }
        launchSafely { tileLock.withLock {
            // Exporting again replaces the room's earlier export instead of adding a second set.
            container.tileMaps.listRoomTiles(room.id).mapNotNull { it.findingId }.distinct().forEach { old ->
                container.findings.delete(old)
            }
            container.tileMaps.listRoomTiles(room.id).filter { it.findingId != null }.forEach {
                container.tileMaps.saveCell(it.copy(findingId = null))
            }
            val pngBytes = TileHeatmapBitmap.renderPng(room.name, st.cells, st.summary, st.screeningModeLabel)
            val flagged = st.cells.filter {
                it.verdict == TileScreeningVerdict.ACOUSTIC_ANOMALY.name || it.verdict == TileScreeningVerdict.UNCERTAIN.name
            }
            if (flagged.isEmpty()) {
                // Record a room-level commissioning pass finding with the heatmap image
                val findingId = UUID.randomUUID().toString()
                val mapMedia = container.mediaStore.save(inspectionId, findingId, MediaKind.PHOTO, "png", pngBytes)
                val finding = Finding(
                    id = findingId,
                    inspectionId = inspectionId,
                    roomId = room.id,
                    type = FindingType.OTHER,
                    source = FindingSource.TAP,
                    confidence = 0.90f,
                    surfaceLabel = "floor tile grid (${st.gridRows}x${st.gridCols})",
                    note = "Acoustic tile map: ${st.summary.testedTiles}/${st.summary.totalTiles} tiles screened, 0 acoustic anomalies (${st.screeningModeLabel}).",
                    createdAt = System.currentTimeMillis(),
                    modelName = classifier.modelName,
                    modelVersion = classifier.modelVersion,
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                    expectedSpec = "${st.tileType} uniformly bonded floor/wall tiles",
                    observedCondition = "${st.summary.testedTiles} tiles consistent with solid baseline (0.0% anomaly)",
                )
                container.findings.add(finding, listOf(mapMedia))
                // Every screened tile points at the room's map finding, so a re-export can replace it.
                container.tileMaps.listRoomTiles(room.id).filter { it.sampleCount > 0 }.forEach {
                    container.tileMaps.saveCell(it.copy(findingId = findingId))
                }
            } else {
                flagged.forEachIndexed { idx, cell ->
                    val findingId = UUID.randomUUID().toString()
                    val mediaList = mutableListOf<com.gharparakh.data.Media>()
                    if (idx == 0) {
                        mediaList += container.mediaStore.save(inspectionId, findingId, MediaKind.PHOTO, "png", pngBytes)
                    }
                    cell.audioPath?.let { rel ->
                        val wavFile = File(getApplication<Application>().filesDir, rel)
                        if (wavFile.exists()) {
                            mediaList += container.mediaStore.save(inspectionId, findingId, MediaKind.AUDIO, "wav", wavFile.readBytes())
                        }
                    }
                    val isAnomaly = cell.verdict == TileScreeningVerdict.ACOUSTIC_ANOMALY.name
                    val pct = (cell.anomalyScore * 100).roundToInt()
                    val roomPct = String.format(Locale.US, "%.1f%%", st.summary.anomalyPercent)
                    val finding = Finding(
                        id = findingId,
                        inspectionId = inspectionId,
                        roomId = room.id,
                        type = FindingType.HOLLOW_TILE,
                        source = FindingSource.TAP,
                        confidence = cell.confidence.toFloat(),
                        surfaceLabel = "Tile ${cell.tileNumber} (${st.tileType})",
                        note = if (isAnomaly) {
                            "Tile ${cell.tileNumber}: hollow-like acoustic anomaly ($pct% anomaly index over ${cell.sampleCount} taps; room anomaly rate $roomPct). Verify physically."
                        } else {
                            "Tile ${cell.tileNumber}: uncertain acoustic response over ${cell.sampleCount} taps; physical recheck advised."
                        },
                        createdAt = System.currentTimeMillis(),
                        modelName = classifier.modelName,
                        modelVersion = classifier.modelVersion,
                        userConfirmed = true,
                        verificationStatus = if (isAnomaly) "screening" else "manual_verification",
                        expectedSpec = "${st.tileType} full mortar bed bonding",
                        observedCondition = if (isAnomaly) "Hollow-like acoustic anomaly on ${cell.tileNumber}" else "Uncertain acoustic response on ${cell.tileNumber}",
                    )
                    container.findings.add(finding, mediaList)
                    container.tileMaps.listRoomTiles(room.id).firstOrNull { it.id == cell.id }?.let {
                        container.tileMaps.saveCell(it.copy(findingId = findingId))
                    }
                }
            }
            _state.update { it.copy(exportedToReport = true, exporting = false) }
        } }
    }

    // ---- DoorCheck & WaterFlow Guided 4s Audio Evidence ----

    fun startGuidedClip(seconds: Int = 4) {
        if (!_state.value.listening || _state.value.clipRecording) return
        val totalSamples = sampleRate * seconds
        clipFilled = 0
        clipBuffer = FloatArray(totalSamples)
        _state.update { it.copy(clipRecording = true, clipProgress = 0f, clipWavBytes = null, clipMetrics = null, doorSaved = false, waterSaved = false) }
    }

    private fun finishGuidedClip(samples: FloatArray) {
        var peak = 0.0
        var sumSq = 0.0
        var crossings = 0
        for (i in samples.indices) {
            val v = samples[i].toDouble()
            peak = maxOf(peak, abs(v))
            sumSq += v * v
            if (i > 0 && (samples[i - 1] >= 0f) != (samples[i] >= 0f)) crossings++
        }
        val rms = sqrt(sumSq / samples.size.coerceAtLeast(1))
        val peakDb = if (peak > 1e-9) 20.0 * log10(peak) else -99.0
        val rmsDb = if (rms > 1e-9) 20.0 * log10(rms) else -99.0
        val metrics = ClipAcousticMetrics(
            durationSec = samples.size.toDouble() / sampleRate,
            peakDbfs = peakDb,
            rmsDbfs = rmsDb,
            crestDb = (peakDb - rmsDb).coerceAtLeast(0.0),
            zeroCrossingsHz = crossings.toDouble() * sampleRate / samples.size.coerceAtLeast(1),
        )
        val wav = Wav.toBytes(PcmAudio(sampleRate, samples.copyOf()))
        _state.update { it.copy(clipRecording = false, clipProgress = 1f, clipWavBytes = wav, clipMetrics = metrics) }
    }

    fun updateDoorForm(
        label: String = _state.value.doorFixtureLabel,
        smooth: Boolean = _state.value.doorSmoothOperation,
        lockOk: Boolean = _state.value.doorLockConfirmed,
        abnormalSound: Boolean = _state.value.doorAbnormalSound,
        damage: Boolean = _state.value.doorVisibleDamage,
        note: String = _state.value.doorNote,
    ) {
        _state.update {
            it.copy(
                doorFixtureLabel = label,
                doorSmoothOperation = smooth,
                doorLockConfirmed = lockOk,
                doorAbnormalSound = abnormalSound,
                doorVisibleDamage = damage,
                doorNote = note,
                doorSaved = false,
            )
        }
    }

    fun saveDoorCheckFinding() {
        val st = _state.value
        val room = st.activeRoom ?: return
        if (st.signed) return
        launchSafely {
            val id = UUID.randomUUID().toString()
            val media = st.clipWavBytes?.let {
                listOf(container.mediaStore.save(inspectionId, id, MediaKind.AUDIO, "wav", it))
            }.orEmpty()
            val issues = buildList {
                if (!st.doorSmoothOperation) add("rough/binding travel")
                if (!st.doorLockConfirmed) add("latch/lock malfunction")
                if (st.doorAbnormalSound) add("abnormal hinge/frame sound recorded")
                if (st.doorVisibleDamage) add("visible surface/frame damage")
            }
            val summaryText = if (issues.isEmpty()) "Smooth operation and latch engagement confirmed by user" else issues.joinToString(", ")
            val noteText = listOfNotNull(
                "DoorCheck (${st.doorFixtureLabel}): $summaryText.",
                st.clipMetrics?.let { String.format(Locale.US, "Audio %.1fs (peak %.1f dBFS, RMS %.1f dBFS).", it.durationSec, it.peakDbfs, it.rmsDbfs) },
                st.doorNote.trim().takeIf { it.isNotEmpty() },
            ).joinToString(" ")
            container.findings.add(
                Finding(
                    id = id,
                    inspectionId = inspectionId,
                    roomId = room.id,
                    type = if (st.doorVisibleDamage) FindingType.FINISH_DEFECT else FindingType.OTHER,
                    source = FindingSource.SOUNDSENSE,
                    surfaceLabel = st.doorFixtureLabel,
                    note = noteText,
                    createdAt = System.currentTimeMillis(),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                    expectedSpec = "Smooth door/window travel and positive latch engagement",
                    observedCondition = summaryText,
                ),
                media,
            )
            _state.update { it.copy(doorSaved = true) }
        }
    }

    fun updateWaterForm(
        label: String = _state.value.waterFixtureLabel,
        condition: String = _state.value.waterCondition,
        leak: Boolean = _state.value.waterLeakObserved,
        confirmed: Boolean = _state.value.waterUserConfirmed,
        note: String = _state.value.waterNote,
    ) {
        _state.update {
            it.copy(
                waterFixtureLabel = label,
                waterCondition = condition,
                waterLeakObserved = leak,
                waterUserConfirmed = confirmed,
                waterNote = note,
                waterSaved = false,
            )
        }
    }

    fun playControlledStereoPing() {
        if (_state.value.playingTone) return
        _state.update { it.copy(playingTone = true) }
        viewModelScope.launch {
            // Mute tap onset detector briefly while speaker sweep plays
            pipeline?.muteUntil(samplesSeen + (sampleRate * 500L / 1000L))
            runCatching { SoundSenseTonePlayer.playControlledStereoSweep() }
                .onFailure { Log.w(LOG_TAG, "stereo sweep failed", it) }
            delay(60)
            _state.update { it.copy(playingTone = false) }
        }
    }

    fun saveWaterFlowFinding() {
        val st = _state.value
        val room = st.activeRoom ?: return
        if (st.signed || !st.waterUserConfirmed) return
        launchSafely {
            val id = UUID.randomUUID().toString()
            val media = st.clipWavBytes?.let {
                listOf(container.mediaStore.save(inspectionId, id, MediaKind.AUDIO, "wav", it))
            }.orEmpty()
            val cond = buildString {
                append(st.waterCondition)
                if (st.waterLeakObserved) append("; visible leakage observed")
            }
            val noteText = listOfNotNull(
                "WaterFlow (${st.waterFixtureLabel}): $cond (user-confirmed).",
                st.clipMetrics?.let { String.format(Locale.US, "Audio %.1fs (RMS %.1f dBFS, ZCR %.0f Hz).", it.durationSec, it.rmsDbfs, it.zeroCrossingsHz) },
                st.waterNote.trim().takeIf { it.isNotEmpty() },
            ).joinToString(" ")
            container.findings.add(
                Finding(
                    id = id,
                    inspectionId = inspectionId,
                    roomId = room.id,
                    type = if (st.waterLeakObserved) FindingType.DAMP_PATCH else FindingType.OTHER,
                    source = FindingSource.SOUNDSENSE,
                    surfaceLabel = st.waterFixtureLabel,
                    note = noteText,
                    createdAt = System.currentTimeMillis(),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                    expectedSpec = "Steady water pressure, leak-free joints and free drainage",
                    observedCondition = cond,
                ),
                media,
            )
            _state.update { it.copy(waterSaved = true) }
        }
    }

    fun resolveAudioFile(relativePath: String?): File? =
        relativePath?.let { File(getApplication<Application>().filesDir, it) }?.takeIf { it.exists() }

    private fun buildBaseline(cells: List<TileInspectionCell>): RoomBaselineProfile? {
        val feats = cells.filter { it.isBaseline }.mapNotNull { TileMapCodec.decodeFeatures(it.featuresJson) }
        return RoomBaselineProfile.fromBaselineFeatures(feats)
    }

    override fun onCleared() {
        stopListening()
    }
}

/** How long after picking a tile, or after its last knock, knocks still count for it. */
private const val TILE_LISTEN_MS = 15_000L
