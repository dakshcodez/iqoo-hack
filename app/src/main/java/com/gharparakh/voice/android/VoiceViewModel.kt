package com.gharparakh.voice.android

import android.app.Application
import android.net.Uri
import android.os.storage.StorageManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gharparakh.AppContainer
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.Hashing
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.LatencyTracker
import com.gharparakh.voice.FindingFact
import com.gharparakh.voice.KeywordParser
import com.gharparakh.voice.LlmParser
import com.gharparakh.voice.LlmSummaryDrafter
import com.gharparakh.voice.ParseResult
import com.gharparakh.voice.ParserKind
import com.gharparakh.voice.RoomRef
import com.gharparakh.voice.SummaryDraft
import com.gharparakh.voice.SummaryInput
import com.gharparakh.voice.TemplateSummaryDrafter
import com.gharparakh.voice.VoiceContext
import com.gharparakh.voice.VoiceIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Where the LLM model pack stands. */
sealed interface LlmStatus {
    data object Checking : LlmStatus
    data class Missing(val path: String) : LlmStatus
    data class HashMismatch(val path: String) : LlmStatus
    /** Pack present and hash checked; [loadMs] is set once it has loaded in this session. */
    data class Ready(val hashMs: Long, val loadMs: Long? = null, val loading: Boolean = false) : LlmStatus
    data class Failed(val message: String) : LlmStatus
    /** Copying a picked model file into the app's model folder; [percent] of the bytes so far. */
    data class Importing(val percent: Int) : LlmStatus
    /** An import did not replace the pack; [detail] is the system's message for a failed copy. */
    data class ImportFailed(val problem: ImportProblem, val detail: String? = null) : LlmStatus
}

enum class ImportProblem { NO_STORAGE, NO_SPACE, COPY, WRONG_FILE }

/** Room left free beyond the model's own size when importing it. */
private const val SPACE_MARGIN_BYTES = 64L shl 20

enum class SaveOutcome { SAVED, SIGNED, FAILED }

/** A one-line message after confirming an intent. */
sealed interface VoiceNotice {
    data class Saved(val type: FindingType, val roomName: String) : VoiceNotice
    data object Signed : VoiceNotice
    data object SaveFailed : VoiceNotice
    /** A finding with no room named and no current room: nothing was saved. */
    data object NoRoom : VoiceNotice
    data class RoomChanged(val roomName: String) : VoiceNotice
    data object GoTap : VoiceNotice
    data object GoPhoto : VoiceNotice
    data object GoFinish : VoiceNotice
}

data class VoiceUiState(
    val languageTag: String = "en-IN",
    val sttMode: String = AndroidSpeechToText.MODE_NONE,
    val listening: Boolean = false,
    val partial: String = "",
    val transcript: String = "",
    val sttLatencyMs: Long? = null,
    /** A [android.speech.SpeechRecognizer] error code from the last attempt, or null. */
    val sttError: Int? = null,
    val parsing: Boolean = false,
    val pending: ParseResult? = null,
    val pendingTranscript: String = "",
    val notice: VoiceNotice? = null,
    val rooms: List<FlatRoom> = emptyList(),
    val currentRoomId: String? = null,
    val llm: LlmStatus = LlmStatus.Checking,
    val useLlm: Boolean = false,
    val llmLabel: String? = null,
    val summaryLanguage: String = "en",
    val summary: SummaryDraft? = null,
    val summaryBusy: Boolean = false,
    val summaryLlmFailure: String? = null,
    val summaryLatencyMs: Double? = null,
) {
    val currentRoom: FlatRoom? get() = rooms.firstOrNull { it.id == currentRoomId }
}

/**
 * VoiceGuide screen logic. Speech and the LLM run off the main thread; database writes on IO.
 * Nothing is saved until the user confirms the parsed intent.
 */
class VoiceViewModel(private val app: Application, private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private val keyword = KeywordParser()
    private val sttLatency = LatencyTracker("voice-stt")
    private val parseLatency = LatencyTracker("voice-parse")
    private var engine: LiteRtLmEngine? = null
    private var inspectionId: String? = null

    init {
        refreshPack()
    }

    private fun refreshPack() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                runCatching { ModelPackChecker.check(app) }.getOrElse { ModelPackStatus.Missing(it.message ?: "?") }
            }
            _state.update {
                when (status) {
                    is ModelPackStatus.Missing -> it.copy(llm = LlmStatus.Missing(status.expectedPath), useLlm = false)
                    is ModelPackStatus.HashMismatch -> it.copy(llm = LlmStatus.HashMismatch(status.path), useLlm = false)
                    is ModelPackStatus.Ready -> {
                        engine?.close()
                        engine = LiteRtLmEngine(status.file, app.cacheDir)
                        it.copy(llm = LlmStatus.Ready(status.hashMs), useLlm = true, llmLabel = engine?.label)
                    }
                    ModelPackStatus.Checking -> it
                }
            }
        }
    }

    /**
     * Setup step, not part of the inspection: copies a model file the user downloaded on the phone
     * into a `.part` file beside the pack and checks its SHA-256 there. Only a file that matches
     * replaces the pack; a wrong, partial or cancelled copy is deleted and never loaded.
     */
    fun importPack(uri: Uri) {
        if (_state.value.llm is LlmStatus.Importing) return
        _state.update { it.copy(llm = LlmStatus.Importing(0), useLlm = false) }
        viewModelScope.launch {
            val problem = withContext(Dispatchers.IO) {
                val target = VoiceLlmModel.packFile(app) ?: return@withContext ImportProblem.NO_STORAGE to null
                val dir = target.parentFile ?: return@withContext ImportProblem.NO_STORAGE to null
                dir.mkdirs()
                val tmp = java.io.File(dir, target.name + ".part")
                try {
                    val total = runCatching {
                        app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                    }.getOrNull()?.takeIf { it > 0 }
                    if (total != null && allocatableBytes(dir)?.let { it < total + SPACE_MARGIN_BYTES } == true) {
                        return@withContext ImportProblem.NO_SPACE to null
                    }
                    val input = app.contentResolver.openInputStream(uri)
                        ?: return@withContext ImportProblem.COPY to null
                    input.use {
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(1 shl 20)
                            var copied = 0L
                            var lastPct = -1
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                copied += n
                                val pct = total?.let { (copied * 100 / it).toInt().coerceIn(0, 99) } ?: 0
                                if (pct != lastPct) { lastPct = pct; _state.update { it.copy(llm = LlmStatus.Importing(pct)) } }
                            }
                        }
                    }
                    _state.update { it.copy(llm = LlmStatus.Checking) }
                    val hash = Hashing.sha256Hex(tmp)
                    if (!hash.equals(VoiceLlmModel.INFO.sha256, ignoreCase = true)) {
                        Log.w(LOG_TAG, "voice llm import: picked file hash $hash does not match")
                        return@withContext ImportProblem.WRONG_FILE to null
                    }
                    if (target.exists() && !target.delete()) return@withContext ImportProblem.COPY to null
                    if (!tmp.renameTo(target)) return@withContext ImportProblem.COPY to null
                    ModelPackChecker.markVerified(target)
                    Log.i(LOG_TAG, "voice llm pack imported: ${target.length()} bytes")
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "voice llm pack import failed", e)
                    ImportProblem.COPY to (e.message ?: e.javaClass.simpleName)
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }
            if (problem != null) {
                _state.update { it.copy(llm = LlmStatus.ImportFailed(problem.first, problem.second)) }
                return@launch
            }
            refreshPack()
        }
    }

    /** Bytes the system can make free in [dir]'s volume, or null when it cannot tell. */
    private fun allocatableBytes(dir: java.io.File): Long? = runCatching {
        val storage = app.getSystemService(StorageManager::class.java)
        storage.getAllocatableBytes(storage.getUuidForPath(dir))
    }.getOrNull()

    fun bind(inspectionId: String, roomId: String) {
        if (this.inspectionId == inspectionId) return
        this.inspectionId = inspectionId
        _state.update { it.copy(currentRoomId = roomId) }
        viewModelScope.launch {
            container.inspections.observeRooms(inspectionId).collect { rooms -> _state.update { it.copy(rooms = rooms) } }
        }
        viewModelScope.launch {
            val lang = withContext(Dispatchers.IO) { container.inspections.snapshot(inspectionId)?.inspection?.language }
            if (lang != null) _state.update { it.copy(summaryLanguage = lang, languageTag = if (lang == "hi") "hi-IN" else "en-IN") }
        }
    }

    // ---- Speech --------------------------------------------------------------------------------

    fun setSttMode(mode: String) = _state.update { it.copy(sttMode = mode) }
    fun setLanguage(tag: String) = _state.update { it.copy(languageTag = tag) }

    fun onSpeech(event: SpeechToText.Event) {
        when (event) {
            SpeechToText.Event.Ready -> _state.update { it.copy(listening = true, partial = "", sttError = null, notice = null) }
            is SpeechToText.Event.Partial -> _state.update { it.copy(partial = event.text) }
            is SpeechToText.Event.Final -> {
                _state.update { it.copy(listening = false, partial = "", transcript = event.text, sttLatencyMs = event.latencyMs) }
                event.latencyMs?.let { sttLatency.record(it.toDouble(), "mode=${_state.value.sttMode} lang=${_state.value.languageTag}") }
                if (event.text.isNotBlank()) parse(event.text)
            }
            is SpeechToText.Event.Error -> _state.update { it.copy(listening = false, partial = "", sttError = event.code) }
        }
    }

    fun stoppedListening() = _state.update { it.copy(listening = false) }
    fun setTranscript(text: String) = _state.update { it.copy(transcript = text) }

    // ---- Parsing -------------------------------------------------------------------------------

    fun setUseLlm(on: Boolean) = _state.update { it.copy(useLlm = on && it.llm is LlmStatus.Ready) }

    fun parse(text: String = _state.value.transcript) {
        if (text.isBlank() || _state.value.parsing) return
        val s = _state.value
        val ctx = voiceContext(s)
        val llmEngine = engine.takeIf { s.useLlm }
        _state.update { it.copy(parsing = true, notice = null, pending = null) }
        if (llmEngine != null && !llmEngine.loaded) markLlmLoading(true)
        viewModelScope.launch {
            val result = if (llmEngine != null) LlmParser(llmEngine, keyword).parse(text, ctx) else keyword.parse(text, ctx)
            parseLatency.record(result.latencyMs, "parser=${result.parser} llmFailure=${result.llmFailure}")
            if (llmEngine != null) markLlmLoading(false, llmEngine.lastLoadMs)
            _state.update { it.copy(parsing = false, pending = result, pendingTranscript = text) }
        }
    }

    private fun markLlmLoading(loading: Boolean, loadMs: Long? = null) = _state.update { s ->
        val llm = s.llm as? LlmStatus.Ready ?: return@update s
        s.copy(llm = llm.copy(loading = loading, loadMs = loadMs ?: llm.loadMs))
    }

    private fun voiceContext(s: VoiceUiState) = VoiceContext(
        rooms = s.rooms.map { RoomRef(it.code, it.name) },
        currentRoomCode = s.currentRoom?.code,
    )

    /** Replaces the pending intent after the user edited it in the card. */
    fun editPending(intent: VoiceIntent) = _state.update { s -> s.copy(pending = s.pending?.copy(intent = intent)) }

    fun cancelPending() = _state.update { it.copy(pending = null) }

    fun confirmPending() {
        val s = _state.value
        val result = s.pending ?: return
        val intent = result.intent ?: return
        _state.update { it.copy(pending = null) }
        when (intent) {
            is VoiceIntent.AddFinding -> save(intent, result.parser)
            is VoiceIntent.SetRoom -> {
                val room = s.rooms.firstOrNull { it.code.equals(intent.roomCode, ignoreCase = true) } ?: return
                _state.update { it.copy(currentRoomId = room.id, notice = VoiceNotice.RoomChanged(room.name)) }
            }
            VoiceIntent.StartTapMode -> _state.update { it.copy(notice = VoiceNotice.GoTap) }
            VoiceIntent.CapturePhoto -> _state.update { it.copy(notice = VoiceNotice.GoPhoto) }
            VoiceIntent.FinishInspection -> _state.update { it.copy(notice = VoiceNotice.GoFinish) }
            VoiceIntent.ReadSummary -> draftSummary(withLlm = false)
        }
    }

    private fun save(intent: VoiceIntent.AddFinding, parser: ParserKind) {
        val s = _state.value
        val inspection = inspectionId ?: return
        val room = s.rooms.firstOrNull { it.code.equals(intent.roomCode, ignoreCase = true) } ?: s.currentRoom
        if (room == null) {
            _state.update { it.copy(notice = VoiceNotice.NoRoom) }
            return
        }
        val finding = Finding(
            id = UUID.randomUUID().toString(),
            inspectionId = inspection,
            roomId = room.id,
            type = intent.type,
            source = FindingSource.VOICE,
            surfaceLabel = intent.surface,
            note = intent.note,
            createdAt = System.currentTimeMillis(),
            // Which parser read the words, so a reviewer can tell keyword matches from LLM output.
            modelName = if (parser == ParserKind.LLM) VoiceLlmModel.INFO.name else "voice-keyword",
            modelVersion = if (parser == ParserKind.LLM) VoiceLlmModel.INFO.version else "1",
        )
        viewModelScope.launch {
            val notice = withContext(Dispatchers.IO) {
                try {
                    container.findings.add(finding)
                    VoiceNotice.Saved(intent.type, room.name)
                } catch (e: IllegalStateException) {
                    Log.w(LOG_TAG, "voice finding refused: ${e.message}")
                    VoiceNotice.Signed
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "voice finding not saved", e)
                    VoiceNotice.SaveFailed
                }
            }
            _state.update { it.copy(notice = notice) }
        }
    }

    // ---- Summary -------------------------------------------------------------------------------

    fun setSummaryLanguage(lang: String) = _state.update { it.copy(summaryLanguage = lang) }

    fun draftSummary(withLlm: Boolean) {
        val inspection = inspectionId ?: return
        if (_state.value.summaryBusy) return
        val lang = _state.value.summaryLanguage
        val llmEngine = engine.takeIf { withLlm && _state.value.llm is LlmStatus.Ready }
        _state.update { it.copy(summaryBusy = true, summaryLlmFailure = null) }
        if (llmEngine != null && !llmEngine.loaded) markLlmLoading(true)
        viewModelScope.launch {
            val input = withContext(Dispatchers.IO) { summaryInput(inspection) }
            if (input == null) {
                _state.update { it.copy(summaryBusy = false) }
                return@launch
            }
            val (draft, failure, latency) = if (llmEngine != null) {
                LlmSummaryDrafter(llmEngine).draft(input, lang).let { Triple(it.draft, it.llmFailure, it.latencyMs) }
            } else {
                Triple(TemplateSummaryDrafter.draft(input, lang), null, null)
            }
            if (llmEngine != null) markLlmLoading(false, llmEngine.lastLoadMs)
            _state.update { it.copy(summary = draft, summaryBusy = false, summaryLlmFailure = failure, summaryLatencyMs = latency) }
        }
    }

    private suspend fun summaryInput(inspectionId: String): SummaryInput? {
        val snap = container.inspections.snapshot(inspectionId) ?: return null
        val codeOf = snap.rooms.associate { it.id to it.code }
        return SummaryInput(
            flatLabel = snap.inspection.flatLabel,
            rooms = snap.rooms.map { RoomRef(it.code, it.name) },
            findings = snap.findings.map { fw ->
                val f = fw.finding
                FindingFact(f.type, codeOf[f.roomId] ?: "?", f.source, f.severity, f.surfaceLabel)
            },
        )
    }

    fun editSummary(text: String) = _state.update { s -> s.copy(summary = s.summary?.copy(text = text, confirmedByUser = false)) }

    /**
     * Marks the draft as confirmed. It stays in this screen only: report.json has a summary field
     * but no data-layer hook stores one yet (see the VoiceGuide note in ARCHITECTURE.md 5.5).
     */
    fun confirmSummary() = _state.update { s -> s.copy(summary = s.summary?.copy(confirmedByUser = true)) }

    override fun onCleared() {
        engine?.close()
        engine = null
    }
}
