package com.gharparakh.promise.android

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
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
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.promise.ComparisonVerdict
import com.gharparakh.promise.ExtractedRoomSpecs
import com.gharparakh.promise.PromiseComparator
import com.gharparakh.promise.PromiseStatus
import com.gharparakh.promise.PropertyObservation
import com.gharparakh.promise.SpecExtractor
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.vision.SceneSummary
import com.gharparakh.vision.android.HouseholdDetector
import com.gharparakh.vision.android.SurfaceSegmenter
import com.gharparakh.voice.android.LiteRtLmEngine
import com.gharparakh.voice.android.ModelPackChecker
import com.gharparakh.voice.android.ModelPackStatus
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PromiseCheckUiState(
    val inspectionId: String = "",
    val flatLabel: String = "",
    val signed: Boolean = false,
    val rooms: List<FlatRoom> = emptyList(),
    val documentName: String = "",
    val pageCount: Int = 0,
    val rawDocumentText: String = "",
    val extractedJsonPreview: String = "",
    val processingBusy: Boolean = false,
    val busyMessage: String = "",
    val useLlmWhenAvailable: Boolean = false,
    val llmPackAvailable: Boolean = false,
    val requirements: List<PromiseRequirement> = emptyList(),
    val filterRoom: String? = null,
    val filterStatus: String? = null,
    val activeReqId: String? = null,
    val lastOcrConfidence: Int? = null,
    val lastOcrSource: String? = null,
    val error: String? = null,
) {
    val activeRequirement: PromiseRequirement?
        get() = requirements.firstOrNull { it.id == activeReqId }

    val filteredRequirements: List<PromiseRequirement>
        get() = requirements.filter { req ->
            (filterRoom == null || req.roomName.equals(filterRoom, ignoreCase = true)) &&
                (filterStatus == null || req.status == filterStatus)
        }

    val matchedCount: Int get() = requirements.count { it.status == PromiseStatus.MATCHED.name }
    val mismatchCount: Int get() = requirements.count { it.status == PromiseStatus.POSSIBLE_MISMATCH.name || it.status == PromiseStatus.MISSING.name }
    val manualCount: Int get() = requirements.count { it.status == PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name }
}

class PromiseCheckViewModel(
    app: Application,
    private val inspectionId: String,
) : AndroidViewModel(app) {
    private val container = (app as App).container
    private fun str(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)
    private fun plural(id: Int, n: Int): String = getApplication<Application>().resources.getQuantityString(id, n, n)

    /** Serialises requirement writes, so a double-tapped Save cannot create two findings. */
    private val writeLock = Mutex()

    /** Runs [block] off the main thread; a failure is logged and shown instead of crashing the app. */
    private fun launchSafely(dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO, block: suspend () -> Unit) {
        viewModelScope.launch(dispatcher) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "PromiseCheck action failed", e)
                _state.update { it.copy(processingBusy = false, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }
    private val _state = MutableStateFlow(PromiseCheckUiState(inspectionId = inspectionId))
    val state: StateFlow<PromiseCheckUiState> = _state.asStateFlow()

    /** Latest ingested document media path + sha256 so generated discrepancies carry document provenance. */
    private var latestDocMedia: Pair<String, String>? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val packReady = ModelPackChecker.check(getApplication()) is ModelPackStatus.Ready
            _state.update { it.copy(llmPackAvailable = packReady) }
        }
        viewModelScope.launch {
            combine(
                container.inspections.observe(inspectionId),
                container.inspections.observeRooms(inspectionId),
                container.promises.observeForInspection(inspectionId),
            ) { inspection, rooms, reqs ->
                Triple(inspection, rooms, reqs)
            }.collect { (inspection, rooms, reqs) ->
                _state.update {
                    it.copy(
                        flatLabel = inspection?.flatLabel.orEmpty(),
                        signed = inspection?.status == InspectionStatus.SIGNED,
                        rooms = rooms,
                        requirements = reqs,
                    )
                }
            }
        }
    }

    fun updateRawText(text: String) {
        _state.update { it.copy(rawDocumentText = text) }
    }

    fun toggleUseLlm(enabled: Boolean) {
        _state.update { it.copy(useLlmWhenAvailable = enabled) }
    }

    fun setFilter(room: String? = _state.value.filterRoom, status: String? = _state.value.filterStatus) {
        _state.update { it.copy(filterRoom = room, filterStatus = status) }
    }

    fun selectRequirement(id: String?) {
        _state.update { it.copy(activeReqId = id) }
    }

    fun loadSampleSpec() {
        if (_state.value.signed) return
        _state.update {
            it.copy(
                documentName = str(R.string.promise_doc_sample),
                pageCount = 1,
                rawDocumentText = SpecExtractor.SAMPLE_INDIAN_BUILDER_SPEC.trim(),
                lastOcrSource = "sample-indian-spec",
                lastOcrConfidence = null,
            )
        }
        extractSpecificationsFromText()
    }

    fun ingestPdf(uri: Uri) {
        if (_state.value.signed || _state.value.processingBusy) return
        _state.update { it.copy(processingBusy = true, busyMessage = str(R.string.promise_busy_pdf), error = null) }
        launchSafely {
            val app = getApplication<Application>()
            val (ocr, previews) = runCatching { OfflineOcrEngine.extractPdf(app, uri) }
                .getOrElse { e ->
                    Log.w(LOG_TAG, "PDF ingest failed", e)
                    _state.update { it.copy(processingBusy = false, error = str(R.string.promise_err_pdf, e.message.orEmpty())) }
                    return@launchSafely
                }
            // Store first rendered page as hashed document evidence
            previews.firstOrNull()?.let { bmp ->
                val jpg = bitmapToJpeg(bmp)
                val stored = container.mediaStore.save(inspectionId, "doc-${System.currentTimeMillis()}", MediaKind.PHOTO, "jpg", jpg)
                latestDocMedia = stored.path to stored.sha256
            }
            previews.forEach { it.recycle() }

            val merged = buildString {
                if (_state.value.rawDocumentText.isNotBlank()) {
                    append(_state.value.rawDocumentText).append("\n\n")
                }
                append(ocr.text)
            }.trim()
            _state.update {
                it.copy(
                    processingBusy = false,
                    documentName = uri.lastPathSegment?.substringAfterLast('/') ?: str(R.string.promise_doc_pdf_default),
                    pageCount = it.pageCount + 1,
                    rawDocumentText = merged,
                    lastOcrConfidence = ocr.meanConfidence,
                    lastOcrSource = "${ocr.source} (${ocr.elapsedMs} ms)",
                )
            }
            if (merged.isNotBlank()) extractSpecificationsFromText()
        }
    }

    fun ingestDocumentImages(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.signed || _state.value.processingBusy) return
        _state.update { it.copy(processingBusy = true, busyMessage = plural(R.plurals.promise_busy_pages, uris.size), error = null) }
        launchSafely {
            val app = getApplication<Application>()
            val sb = StringBuilder(_state.value.rawDocumentText)
            var confSum = 0
            var pagesRead = 0
            var totalMs = 0L

            for (uri in uris) {
                val bmp = decodeBitmap(app, uri) ?: continue
                val jpg = bitmapToJpeg(bmp)
                val stored = container.mediaStore.save(inspectionId, "doc-${System.currentTimeMillis()}", MediaKind.PHOTO, "jpg", jpg)
                latestDocMedia = stored.path to stored.sha256

                val res = OfflineOcrEngine.recognizeBitmap(app, bmp)
                bmp.recycle()
                if (res.text.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append(res.text)
                    confSum += res.meanConfidence ?: 0
                    pagesRead++
                    totalMs += res.elapsedMs
                }
            }

            val fullText = sb.toString().trim()
            _state.update {
                it.copy(
                    processingBusy = false,
                    documentName = if (it.documentName.isBlank()) plural(R.plurals.promise_doc_photographed, it.pageCount + uris.size) else it.documentName,
                    pageCount = it.pageCount + uris.size,
                    rawDocumentText = fullText,
                    lastOcrConfidence = if (pagesRead > 0) confSum / pagesRead else 0,
                    lastOcrSource = "tesseract-lstm (${totalMs} ms)",
                    error = if (pagesRead == 0) str(R.string.promise_err_no_text) else null,
                )
            }
            if (fullText.isNotBlank()) extractSpecificationsFromText()
        }
    }

    fun extractSpecificationsFromText() {
        val st = _state.value
        if (st.signed || st.rawDocumentText.isBlank()) return
        _state.update { it.copy(processingBusy = true, busyMessage = str(R.string.promise_busy_extract), error = null) }
        launchSafely(Dispatchers.Default) {
            val app = getApplication<Application>()
            val roomNames = st.rooms.map { it.name }
            var llmEngine: LiteRtLmEngine? = null
            try {
                if (st.useLlmWhenAvailable) {
                    val pack = ModelPackChecker.check(app)
                    if (pack is ModelPackStatus.Ready) {
                        llmEngine = LiteRtLmEngine(pack.file, app.cacheDir, idleUnloadMs = 15_000)
                    }
                }
                val extracted: List<ExtractedRoomSpecs> = SpecExtractor.extractWithLlmOrFallback(
                    documentText = st.rawDocumentText,
                    llm = llmEngine,
                    validRoomNames = roomNames,
                )
                val jsonPreview = SpecExtractor.toPrettyJson(extracted)
                val docMedia = latestDocMedia
                val now = System.currentTimeMillis()
                val entities = extracted.flatMap { roomGroup ->
                    val matchedRoom = st.rooms.firstOrNull { it.name.equals(roomGroup.room, ignoreCase = true) }
                        ?: st.rooms.firstOrNull { roomGroup.room.contains(it.name, ignoreCase = true) || it.name.contains(roomGroup.room, ignoreCase = true) }
                    roomGroup.requirements.map { req ->
                        PromiseRequirement(
                            id = UUID.randomUUID().toString(),
                            inspectionId = inspectionId,
                            roomId = matchedRoom?.id,
                            roomName = matchedRoom?.name ?: roomGroup.room,
                            itemName = req.item,
                            expectedQuantity = req.quantity,
                            expectedBrand = req.brand,
                            expectedMaterial = req.material,
                            expectedDimension = req.dimensions,
                            expectedFinish = req.finish,
                            installRequirement = req.installationRequirement,
                            sourceDocument = st.documentName.ifBlank { str(R.string.promise_doc_builder_spec) },
                            rawExcerpt = req.rawExcerpt,
                            status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name,
                            docMediaPath = docMedia?.first,
                            docMediaSha256 = docMedia?.second,
                            updatedAt = now,
                        )
                    }
                }
                // The document text accumulates page by page and the sample can be loaded twice, so
                // extraction sees earlier promises again: a promise already listed is not added twice.
                writeLock.withLock {
                    val saved = container.promises.listForInspection(inspectionId)
                    val newKeys = entities.map { promiseKey(it.roomName, it.itemName, it.rawExcerpt) }.toSet()
                    // A promise read from a sentence that is in this text, but which this reading no
                    // longer produces, was misread before (for example one item given another's
                    // material). It goes if nobody has checked it yet; any evidence keeps it.
                    val text = normalizeForMatch(st.rawDocumentText)
                    saved.filter { old ->
                        old.rawExcerpt.isNotBlank() &&
                            promiseKey(old.roomName, old.itemName, old.rawExcerpt) !in newKeys &&
                            text.contains(normalizeForMatch(old.rawExcerpt)) &&
                            old.hasNoEvidence()
                    }.forEach { container.promises.delete(it) }

                    val existing = saved.map { promiseKey(it.roomName, it.itemName, it.rawExcerpt) }.toSet()
                    val fresh = entities.distinctBy { promiseKey(it.roomName, it.itemName, it.rawExcerpt) }
                        .filter { promiseKey(it.roomName, it.itemName, it.rawExcerpt) !in existing }
                    if (fresh.isNotEmpty()) {
                        container.promises.saveAll(inspectionId, fresh)
                    }
                }
                _state.update {
                    it.copy(
                        processingBusy = false,
                        extractedJsonPreview = jsonPreview,
                        error = if (entities.isEmpty()) str(R.string.promise_err_no_items) else null,
                    )
                }
            } finally {
                llmEngine?.close()
                _state.update { it.copy(processingBusy = false) }
            }
        }
    }

    /**
     * Verifies one requirement against a property photograph using staged on-device VisionInspect
     * (EfficientDet-Lite0 + DeepLabV3+) AND offline Tesseract OCR for brand/rating labels.
     */
    fun inspectRequirementWithPhoto(req: PromiseRequirement, photoUri: Uri) {
        if (_state.value.signed || _state.value.processingBusy) return
        _state.update { it.copy(processingBusy = true, busyMessage = str(R.string.promise_busy_vision)) }
        launchSafely {
            val app = getApplication<Application>()
            val bmp = decodeBitmap(app, photoUri)
            if (bmp == null) {
                _state.update { it.copy(processingBusy = false, error = str(R.string.promise_err_photo)) }
                return@launchSafely
            }
            try {
                val jpg = bitmapToJpeg(bmp)
                val stored = container.mediaStore.save(inspectionId, req.id, MediaKind.PHOTO, "jpg", jpg)

                // 1. Staged on-device object & surface detection (loads, runs once, closes immediately)
                val detectedItems = mutableListOf<String>()
                var autoCount: Int? = null
                HouseholdDetector.load(app, container.models)?.use { det ->
                    val objs = det.detect(bmp, minScore = 0.40f)
                    SurfaceSegmenter.load(container.models)?.use { seg ->
                        val mask = seg.segment(bmp)
                        val summary = SceneSummary.of(mask, objs)
                        detectedItems += summary.items.map { it.name.lowercase(Locale.US) }
                    }
                    val targetKey = req.itemName.lowercase(Locale.US)
                    val matchingBoxes = objs.count { o ->
                        (targetKey.contains("sink") && o.label.contains("sink", true)) ||
                            (targetKey.contains("commode") && o.label.contains("toilet", true)) ||
                            (targetKey.contains("ewc") && o.label.contains("toilet", true))
                    }
                    if (matchingBoxes > 0) autoCount = matchingBoxes
                }

                // 2. Offline Tesseract OCR for brand / rating markings
                val ocr = OfflineOcrEngine.recognizeBitmap(app, bmp)
                val parsedLabel = ApplianceLabelParser.parse(ocr.text)
                // Present only on evidence: a detector box for this item, or a count the buyer entered.
                // A scene label or any OCR text is not evidence that this item is installed.
                val obsQty = req.observedQuantity ?: autoCount
                val obs = PropertyObservation(
                    itemPresent = if (obsQty != null) true else null,
                    observedQuantity = obsQty,
                    ocrText = ocr.text,
                    observedBrandOverride = parsedLabel.brand ?: req.observedBrand,
                    detectedSceneItems = detectedItems,
                    userConfirmedMaterial = false,
                    userConfirmedBrand = false,
                )
                val verdict = PromiseComparator.compare(req, obs)
                saveEvaluationAndSyncFinding(
                    req = req.copy(
                        observedQuantity = obsQty,
                        observedBrand = parsedLabel.brand ?: req.observedBrand,
                        detectedObjects = detectedItems.joinToString(", ").ifEmpty { null },
                        ocrLabelText = ocr.text.take(180).ifEmpty { null },
                        verifyMediaPath = stored.path,
                        verifyMediaSha256 = stored.sha256,
                    ),
                    verdict = verdict,
                    verifyPhotoBytes = jpg,
                )
            } finally {
                bmp.recycle()
                _state.update { it.copy(processingBusy = false) }
            }
        }
    }

    fun updateManualVerification(
        req: PromiseRequirement,
        itemPresent: Boolean,
        observedQuantity: Int?,
        observedBrand: String?,
        userConfirmedMaterial: Boolean,
        userConfirmedBrand: Boolean,
        notes: String,
    ) {
        if (_state.value.signed) return
        launchSafely {
            val obs = PropertyObservation(
                itemPresent = itemPresent,
                observedQuantity = if (!itemPresent) 0 else observedQuantity,
                ocrText = req.ocrLabelText,
                observedBrandOverride = observedBrand?.trim()?.ifEmpty { null },
                userConfirmedMaterial = userConfirmedMaterial,
                userConfirmedBrand = userConfirmedBrand,
                notes = notes,
            )
            val verdict = PromiseComparator.compare(req, obs)
            val summaryWithNote = listOfNotNull(
                verdict.observedSummary,
                notes.trim().takeIf { it.isNotEmpty() },
            ).joinToString(" · ")
            saveEvaluationAndSyncFinding(
                req = req.copy(
                    observedQuantity = if (!itemPresent) 0 else observedQuantity,
                    observedBrand = observedBrand?.trim()?.ifEmpty { null },
                ),
                verdict = verdict.copy(observedSummary = summaryWithNote),
                verifyPhotoBytes = null,
            )
        }
    }

    private suspend fun saveEvaluationAndSyncFinding(
        req: PromiseRequirement,
        verdict: ComparisonVerdict,
        verifyPhotoBytes: ByteArray?,
    ) = writeLock.withLock {
        // The finding link as stored now: an earlier save may have replaced the one the screen saw.
        val stored = container.promises.get(req.id)
        saveEvaluationLocked(if (stored != null) req.copy(findingId = stored.findingId) else req, verdict, verifyPhotoBytes)
    }

    private suspend fun saveEvaluationLocked(
        req: PromiseRequirement,
        verdict: ComparisonVerdict,
        verifyPhotoBytes: ByteArray?,
    ) {
        val rooms = _state.value.rooms
        val targetRoomId = req.roomId ?: rooms.firstOrNull { it.name.equals(req.roomName, ignoreCase = true) }?.id ?: rooms.firstOrNull()?.id
        val isDiscrepancy = verdict.status == PromiseStatus.MISSING || verdict.status == PromiseStatus.POSSIBLE_MISMATCH

        // Remove older linked finding if item was resolved to MATCHED
        if (!isDiscrepancy && req.findingId != null) {
            try {
                container.findings.delete(req.findingId)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "could not delete resolved promise finding ${req.findingId}", e)
            }
        }

        var linkedFindingId: String? = if (isDiscrepancy) req.findingId else null
        if (isDiscrepancy && targetRoomId != null) {
            if (linkedFindingId != null) {
                try {
                    container.findings.delete(linkedFindingId)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "could not replace promise finding $linkedFindingId", e)
                }
            }
            val newId = UUID.randomUUID().toString()
            linkedFindingId = newId
            val media = mutableListOf<com.gharparakh.data.Media>()
            if (verifyPhotoBytes != null) {
                media += container.mediaStore.save(inspectionId, newId, MediaKind.PHOTO, "jpg", verifyPhotoBytes)
            } else if (req.verifyMediaPath != null) {
                val f = File(getApplication<Application>().filesDir, req.verifyMediaPath)
                if (f.exists()) media += container.mediaStore.save(inspectionId, newId, MediaKind.PHOTO, "jpg", f.readBytes())
            }
            req.docMediaPath?.let { docRel ->
                val df = File(getApplication<Application>().filesDir, docRel)
                if (df.exists()) media += container.mediaStore.save(inspectionId, newId, MediaKind.PHOTO, "jpg", df.readBytes())
            }

            val promisedText = PromiseComparator.formatPromised(req)
            val finding = Finding(
                id = newId,
                inspectionId = inspectionId,
                roomId = targetRoomId,
                type = FindingType.OTHER,
                source = FindingSource.PROMISE,
                surfaceLabel = "${req.roomName} — ${req.itemName}",
                note = "PromiseCheck (${verdict.status.label}): Promised $promisedText | Observed: ${verdict.observedSummary}.",
                createdAt = System.currentTimeMillis(),
                userConfirmed = true,
                verificationStatus = verdict.status.name.lowercase(Locale.US),
                expectedSpec = promisedText,
                observedCondition = verdict.observedSummary,
            )
            container.findings.add(finding, media)
        }

        container.promises.save(
            req.copy(
                roomId = targetRoomId,
                observedCondition = verdict.observedSummary,
                status = verdict.status.name,
                findingId = linkedFindingId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun decodeBitmap(app: Application, uri: Uri): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxSide = maxOf(info.size.width, info.size.height)
            if (maxSide > 2000) {
                val s = 2000f / maxSide
                decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            }
        }
    }.getOrNull()

    private fun bitmapToJpeg(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }
}

private fun normalizeForMatch(text: String): String =
    text.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

/** True while a promise holds only what was read from the document: no photo, observation or finding. */
private fun PromiseRequirement.hasNoEvidence(): Boolean =
    status == PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name &&
        findingId == null && verifyMediaPath == null &&
        observedQuantity == null && observedBrand == null && observedCondition.isBlank() &&
        detectedObjects == null && ocrLabelText == null

private fun promiseKey(room: String, item: String, excerpt: String): String =
    listOf(room, item, excerpt).joinToString("|") { it.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ") }
