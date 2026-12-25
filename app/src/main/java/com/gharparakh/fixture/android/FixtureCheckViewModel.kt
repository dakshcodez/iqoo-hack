package com.gharparakh.fixture.android

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gharparakh.App
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.MediaKind
import com.gharparakh.fixture.FixtureCategory
import com.gharparakh.fixture.FixtureCommissioningLogic
import com.gharparakh.fixture.FixtureOpStatus
import com.gharparakh.promise.android.ApplianceLabelParser
import com.gharparakh.promise.android.OfflineOcrEngine
import com.gharparakh.tap.android.AudioCapture
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Wav
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.vision.android.CrackClassifier
import com.gharparakh.vision.android.HouseholdDetector
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class FixtureCheckUiState(
    val inspectionId: String = "",
    val flatLabel: String = "",
    val signed: Boolean = false,
    val rooms: List<FlatRoom> = emptyList(),
    val activeRoom: FlatRoom? = null,
    val activeCategory: FixtureCategory = FixtureCategory.ELECTRICAL,
    val items: List<FixtureCommissionCheck> = emptyList(),
    val expandedId: String? = null,
    val busyMessage: String? = null,
    val recordingForId: String? = null,
    val aiHintByItem: Map<String, String> = emptyMap(),
) {
    val categoryItems: List<FixtureCommissionCheck>
        get() = items.filter { it.category == activeCategory.name }

    val testedCount: Int get() = items.count { it.status != FixtureOpStatus.UNTESTED.name }
    val issueCount: Int get() = items.count { FixtureCommissioningLogic.shouldCreateFinding(it) }
}

class FixtureCheckViewModel(
    app: Application,
    private val inspectionId: String,
    initialRoomId: String?,
) : AndroidViewModel(app) {
    private val container = (app as App).container

    /**
     * Serialises every write to fixture rows. Photo analysis and recordings take seconds; each
     * write re-reads the row and changes only its own columns, so a Save made meanwhile is kept,
     * and a double-tapped Save sees the finding the first one made.
     */
    private val writeLock = Mutex()

    private suspend fun mutate(id: String, change: suspend (FixtureCommissionCheck) -> FixtureCommissionCheck) {
        writeLock.withLock {
            val current = container.fixtures.get(id) ?: return
            container.fixtures.save(change(current))
        }
    }

    /** Runs [block] off the main thread; a failure is logged and shown on the item instead of crashing the app. */
    private fun launchSafely(itemId: String?, block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "FixtureCheck action failed", e)
                _state.update { cur ->
                    cur.copy(
                        busyMessage = null,
                        recordingForId = null,
                        aiHintByItem = if (itemId == null) cur.aiHintByItem else cur.aiHintByItem + (itemId to str(R.string.fixture_action_failed)),
                    )
                }
            }
        }
    }
    private fun str(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)
    private val activeRoomId = MutableStateFlow(initialRoomId)
    private val _state = MutableStateFlow(FixtureCheckUiState(inspectionId = inspectionId))
    val state: StateFlow<FixtureCheckUiState> = _state.asStateFlow()

    private var activeRecorder: AudioCapture? = null

    init {
        viewModelScope.launch {
            combine(
                container.inspections.observe(inspectionId),
                container.inspections.observeRooms(inspectionId),
                activeRoomId,
            ) { inspection, rooms, selId ->
                Triple(inspection, rooms, rooms.firstOrNull { it.id == selId } ?: rooms.firstOrNull())
            }.collect { (inspection, rooms, room) ->
                _state.update {
                    it.copy(
                        flatLabel = inspection?.flatLabel.orEmpty(),
                        signed = inspection?.status == InspectionStatus.SIGNED,
                        rooms = rooms,
                        activeRoom = room,
                    )
                }
                if (room != null) observeRoomFixtures(room)
            }
        }
    }

    private fun observeRoomFixtures(room: FlatRoom) {
        viewModelScope.launch {
            val existing = container.fixtures.listForRoom(room.id)
            if (!_state.value.signed) {
                val promises = container.promises.listForInspection(inspectionId)
                    .filter { it.roomId == room.id || it.roomName.equals(room.name, ignoreCase = true) }
                if (existing.isEmpty()) {
                    val defaults = FixtureCommissioningLogic.defaultChecksForRoom(inspectionId, room.id, room.code, promises)
                    runCatching { container.fixtures.saveAll(inspectionId, defaults) }
                        .onFailure { Log.w(LOG_TAG, "could not seed default fixtures", it) }
                } else {
                    // Promises may have been read after these checks were made: bring the link up to
                    // date on checks nobody has tested yet. A tested check keeps what it was saved with.
                    existing.filter { it.status == FixtureOpStatus.UNTESTED.name && !it.userConfirmed }.forEach { item ->
                        val category = runCatching { FixtureCategory.valueOf(item.category) }.getOrNull() ?: return@forEach
                        val spec = FixtureCommissioningLogic.promisedSpecFor(category, item.fixtureName, promises)
                        if (spec != item.promisedSpec) {
                            try {
                                mutate(item.id) { cur -> if (cur.status == FixtureOpStatus.UNTESTED.name && !cur.userConfirmed) cur.copy(promisedSpec = spec) else cur }
                            } catch (e: Exception) {
                                Log.w(LOG_TAG, "could not refresh promised spec link for ${item.id}", e)
                            }
                        }
                    }
                }
            }
            container.fixtures.observeForRoom(room.id).collect { list ->
                _state.update { cur ->
                    if (cur.activeRoom?.id != room.id) cur else cur.copy(items = list)
                }
            }
        }
    }

    fun selectRoom(roomId: String) {
        activeRoomId.value = roomId
        _state.update { it.copy(expandedId = null) }
    }

    fun selectCategory(category: FixtureCategory) {
        _state.update { it.copy(activeCategory = category, expandedId = null) }
    }

    fun toggleExpand(id: String) {
        _state.update { it.copy(expandedId = if (it.expandedId == id) null else id) }
    }

    fun addCustomFixture(name: String) {
        val st = _state.value
        val room = st.activeRoom ?: return
        if (st.signed || name.isBlank()) return
        val newItem = FixtureCommissionCheck(
            id = UUID.randomUUID().toString(),
            inspectionId = inspectionId,
            roomId = room.id,
            category = st.activeCategory.name,
            fixtureName = name.trim(),
            totalPoints = if (st.activeCategory == FixtureCategory.ELECTRICAL) 2 else null,
            workingPoints = if (st.activeCategory == FixtureCategory.ELECTRICAL) 2 else null,
            updatedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            container.fixtures.save(newItem)
            _state.update { it.copy(expandedId = newItem.id) }
        }
    }

    /**
     * Captures a photo for a fixture and runs category-specific staged on-device AI:
     * - ELECTRICAL: Switchboard faceplate identification + rating/brand OCR.
     * - APPLIANCE: Nameplate OCR (Brand, Model No, Serial No) + HouseholdDetector presence.
     * - PLUMBING / DOOR_WINDOW: Surface damp/defect assist + fixture detection (requires user confirmation).
     */
    fun attachPhotoAndAnalyze(item: FixtureCommissionCheck, photoUri: Uri) {
        if (_state.value.signed) return
        _state.update { it.copy(busyMessage = str(R.string.fixture_busy_analyzing, item.fixtureName)) }
        launchSafely(item.id) {
            val app = getApplication<Application>()
            val bmp = decodeBitmap(app, photoUri)
            if (bmp == null) {
                _state.update { it.copy(busyMessage = null) }
                return@launchSafely
            }
            try {
                val jpg = bitmapToJpeg(bmp)
                val stored = container.mediaStore.save(inspectionId, item.id, MediaKind.PHOTO, "jpg", jpg)
                var updated = item.copy(photoPath = stored.path, photoSha256 = stored.sha256)
                var aiHint = str(R.string.fixture_hint_photo_saved, stored.sha256.take(8))

                when (item.category) {
                    FixtureCategory.ELECTRICAL.name -> {
                        val ocr = OfflineOcrEngine.recognizeBitmap(app, bmp)
                        val parsed = ApplianceLabelParser.parse(ocr.text)
                        val small = Bitmap.createScaledBitmap(bmp, 160, 120, true)
                        val px = IntArray(small.width * small.height)
                        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
                        val luma = IntArray(px.size) { p ->
                            val c = px[p]
                            (((c shr 16) and 0xff) * 77 + ((c shr 8) and 0xff) * 150 + (c and 0xff) * 29) shr 8
                        }
                        val cue = FixtureCommissioningLogic.analyzeSwitchboardImage(luma, small.width, small.height, ocr.text, parsed.brand)
                        small.recycle()
                        updated = updated.copy(brand = parsed.brand ?: updated.brand)
                        aiHint = cue.note
                    }
                    FixtureCategory.APPLIANCE.name -> {
                        val ocr = OfflineOcrEngine.recognizeBitmap(app, bmp)
                        val parsed = ApplianceLabelParser.parse(ocr.text)
                        val seenObjs = mutableListOf<String>()
                        HouseholdDetector.load(app, container.models)?.use { det ->
                            seenObjs += det.detect(bmp, 0.38f).map { it.label }
                        }
                        updated = updated.copy(
                            brand = parsed.brand ?: updated.brand,
                            modelNumber = parsed.modelNumber ?: updated.modelNumber,
                            serialNumber = parsed.serialNumber ?: updated.serialNumber,
                        )
                        aiHint = buildList {
                            parsed.brand?.let { add(str(R.string.fixture_hint_brand, it)) }
                            parsed.modelNumber?.let { add(str(R.string.fixture_hint_model, it)) }
                            parsed.serialNumber?.let { add(str(R.string.fixture_hint_serial, it)) }
                            if (seenObjs.isNotEmpty()) add(str(R.string.fixture_hint_detected, seenObjs.distinct().joinToString()))
                        }.joinToString(" · ").ifEmpty { str(R.string.fixture_hint_nameplate) }
                    }
                    else -> {
                        // Visual moisture/crack assist for Plumbing & Door/Window (never auto-confirmed!)
                        var scoreNote: String? = null
                        CrackClassifier.load(container.models)?.use { clf ->
                            val scores = clf.scores(bmp)
                            if (scores.damp >= 0.72f) scoreNote = str(R.string.fixture_hint_moisture, (scores.damp * 100).toInt())
                            else if (scores.crack >= 0.65f) scoreNote = str(R.string.fixture_hint_crack, (scores.crack * 100).toInt())
                        }
                        scoreNote?.let { aiHint = it }
                    }
                }

                val read = updated
                mutate(item.id) { cur ->
                    cur.copy(
                        photoPath = read.photoPath,
                        photoSha256 = read.photoSha256,
                        brand = cur.brand ?: read.brand,
                        modelNumber = cur.modelNumber ?: read.modelNumber,
                        serialNumber = cur.serialNumber ?: read.serialNumber,
                    )
                }
                _state.update { cur ->
                    cur.copy(busyMessage = null, aiHintByItem = cur.aiHintByItem + (item.id to aiHint))
                }
            } finally {
                bmp.recycle()
            }
        }
    }

    /** Extracts a hashed keyframe evidence photo from a plumbing video clip so PDF & .gpr bundle verify it. */
    fun attachPlumbingVideoKeyframe(item: FixtureCommissionCheck, videoUri: Uri) {
        if (_state.value.signed) return
        _state.update { it.copy(busyMessage = str(R.string.fixture_busy_keyframe)) }
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(app, videoUri)
                val frame = retriever.getFrameAtTime(500_000) ?: retriever.frameAtTime
                if (frame != null) {
                    val jpg = bitmapToJpeg(frame)
                    frame.recycle()
                    val stored = container.mediaStore.save(inspectionId, item.id, MediaKind.PHOTO, "jpg", jpg)
                    mutate(item.id) { it.copy(photoPath = stored.path, photoSha256 = stored.sha256) }
                    _state.update { cur ->
                        cur.copy(
                            busyMessage = null,
                            aiHintByItem = cur.aiHintByItem + (item.id to str(R.string.fixture_hint_video_frame, stored.sha256.take(8))),
                        )
                    }
                } else {
                    _state.update { it.copy(busyMessage = null) }
                }
            } catch (e: Exception) {
                Log.w(LOG_TAG, "video keyframe extraction failed", e)
                _state.update { it.copy(busyMessage = null) }
            } finally {
                runCatching { retriever.release() }
                    .onFailure { Log.w(LOG_TAG, "retriever release failed", it) }
            }
        }
    }

    /** Records a 3.5-second 48 kHz WAV clip of door/window operation or plumbing flow. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun recordOperationAudio(item: FixtureCommissionCheck) {
        if (_state.value.signed || _state.value.recordingForId != null) return
        // Room for 3.5 s at 48 kHz; a slower recorder fills less, and the clip is cut to what was recorded.
        val pcmBuf = FloatArray(48_000 * 35 / 10)
        var filled = 0
        val cap = AudioCapture(
            getApplication(),
            onSilenced = {},
            onBlock = { block, n ->
                synchronized(pcmBuf) {
                    val rem = pcmBuf.size - filled
                    if (rem > 0) {
                        val c = minOf(rem, n)
                        System.arraycopy(block, 0, pcmBuf, filled, c)
                        filled += c
                    }
                }
            },
        )
        val info = runCatching { cap.start() }.getOrElse {
            try { cap.stop() } catch (_: Exception) {}
            return
        }
        activeRecorder = cap
        _state.update { it.copy(recordingForId = item.id) }
        launchSafely(item.id) {
            try {
                kotlinx.coroutines.delay(3_600)
            } finally {
                cap.stop()
                activeRecorder = null
            }
            val clip = synchronized(pcmBuf) { pcmBuf.copyOf(filled) }
            val wav = Wav.toBytes(PcmAudio(info.sampleRate, clip))
            val stored = container.mediaStore.save(inspectionId, item.id, MediaKind.AUDIO, "wav", wav)
            mutate(item.id) { it.copy(audioPath = stored.path, audioSha256 = stored.sha256) }
            _state.update { cur ->
                cur.copy(
                    recordingForId = null,
                    aiHintByItem = cur.aiHintByItem + (item.id to str(R.string.fixture_hint_audio_saved, stored.sha256.take(8))),
                )
            }
        }
    }

    fun saveFixtureEvaluation(
        item: FixtureCommissionCheck,
        status: FixtureOpStatus,
        totalPoints: Int?,
        workingPoints: Int?,
        brand: String?,
        modelNumber: String?,
        serialNumber: String?,
        userConfirmed: Boolean,
        notes: String,
    ) {
        if (_state.value.signed) return
        launchSafely(item.id) { writeLock.withLock {
            // The row as stored now, not as the screen saw it: a photo or recording may have landed since.
            val current = container.fixtures.get(item.id) ?: return@withLock
            val candidate = current.copy(
                status = status.name,
                totalPoints = totalPoints,
                workingPoints = workingPoints,
                brand = brand?.trim()?.ifEmpty { null },
                modelNumber = modelNumber?.trim()?.ifEmpty { null },
                serialNumber = serialNumber?.trim()?.ifEmpty { null },
                userConfirmed = userConfirmed,
                notes = notes.trim(),
                updatedAt = System.currentTimeMillis(),
            )
            val needsFinding = FixtureCommissioningLogic.shouldCreateFinding(candidate)
            if (candidate.findingId != null) {
                try {
                    container.findings.delete(candidate.findingId)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "could not delete previous fixture finding ${candidate.findingId}", e)
                }
            }
            var newFindingId: String? = null
            if (needsFinding) {
                val fid = UUID.randomUUID().toString()
                newFindingId = fid
                val media = mutableListOf<com.gharparakh.data.Media>()
                candidate.photoPath?.let { rel ->
                    val f = File(getApplication<Application>().filesDir, rel)
                    if (f.exists()) media += container.mediaStore.save(inspectionId, fid, MediaKind.PHOTO, "jpg", f.readBytes())
                }
                candidate.audioPath?.let { rel ->
                    val f = File(getApplication<Application>().filesDir, rel)
                    if (f.exists()) media += container.mediaStore.save(inspectionId, fid, MediaKind.AUDIO, "wav", f.readBytes())
                }
                val obs = FixtureCommissioningLogic.formatObservedSummary(candidate)
                val exp = candidate.promisedSpec ?: "Fully operational ${candidate.fixtureName}"
                container.findings.add(
                    Finding(
                        id = fid,
                        inspectionId = inspectionId,
                        roomId = candidate.roomId,
                        type = FixtureCommissioningLogic.findingTypeFor(candidate),
                        source = FindingSource.FIXTURE,
                        surfaceLabel = candidate.fixtureName,
                        note = "FixtureCheck (${candidate.category.lowercase(Locale.US)}): ${candidate.fixtureName} — $obs.",
                        createdAt = System.currentTimeMillis(),
                        userConfirmed = userConfirmed,
                        verificationStatus = if (userConfirmed) "confirmed" else "manual_verification",
                        expectedSpec = exp,
                        observedCondition = obs,
                    ),
                    media,
                )
            }
            container.fixtures.save(candidate.copy(findingId = newFindingId))
        } }
    }

    fun resolveMediaFile(relativePath: String?): File? =
        relativePath?.let { File(getApplication<Application>().filesDir, it) }?.takeIf { it.exists() }

    private fun decodeBitmap(app: Application, uri: Uri): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxSide = maxOf(info.size.width, info.size.height)
            if (maxSide > 1800) {
                val s = 1800f / maxSide
                decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            }
        }
    }.getOrNull()

    private fun bitmapToJpeg(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }

    override fun onCleared() {
        activeRecorder?.stop()
        activeRecorder = null
    }
}
