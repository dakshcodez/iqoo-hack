package com.gharparakh.vision.android

import android.util.Log
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.MediaKind
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.vision.DampHeuristic
import com.gharparakh.vision.DefectClass
import com.gharparakh.vision.Detection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Turns one capture into findings: one CRACK finding if any tile was a crack, one DAMP_PATCH
 * finding if the damp heuristic fired, or one OTHER finding if nothing was detected (the user
 * captured it for a reason). Each finding gets the photo and the overlay as evidence, stored
 * through [MediaFileStore] so the signed report bundle can find them.
 */
class VisionFindingWriter(
    private val findings: FindingRepository,
    private val media: MediaFileStore,
    private val inspectionId: String,
    private val roomId: String,
) : VisionViewModel.VisionFindingSink {

    override suspend fun save(capture: CaptureResult): SaveOutcome = withContext(Dispatchers.IO) {
        try {
            val photo = capture.photo.readBytes()
            val overlay = capture.overlay.takeIf { it.exists() }?.readBytes()
            for (f in findingsFor(capture)) {
                val evidence = buildList {
                    add(media.save(inspectionId, f.id, MediaKind.PHOTO, "jpg", photo))
                    overlay?.let { add(media.save(inspectionId, f.id, MediaKind.OVERLAY, "png", it)) }
                }
                findings.add(f, evidence)
            }
            SaveOutcome.SAVED
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "vision finding refused: ${e.message}")
            SaveOutcome.SIGNED
        } catch (e: Exception) {
            Log.w(LOG_TAG, "vision finding not saved", e)
            SaveOutcome.FAILED
        }
    }

    private fun findingsFor(c: CaptureResult): List<Finding> {
        val byClass = c.detections.groupBy { it.cls }
        val inView = c.scene.items.takeIf { it.isNotEmpty() }
            ?.joinToString(", ", prefix = "; in view: ") { it.name.lowercase() }.orEmpty()
        if (byClass.isEmpty()) {
            return listOf(finding(FindingType.OTHER, null, "Photo captured; no automatic detection$inView", null))
        }
        return byClass.map { (cls, dets) ->
            val best = dets.maxBy { it.score }
            val where = best.surface?.let { " on ${it.name.lowercase()}" }.orEmpty()
            when (cls) {
                DefectClass.CRACK -> finding(
                    FindingType.CRACK, best.score,
                    "Camera: possible crack$where in ${dets.size} area(s), best score ${pct(best)}$inView", best,
                )
                DefectClass.POSSIBLE_FLAKING -> finding(
                    FindingType.FINISH_DEFECT, best.score,
                    "Camera: possible peeling paint or broken plaster$where (surface model, not a diagnosis), score ${pct(best)}$inView", best,
                )
                DefectClass.POSSIBLE_DAMP -> {
                    val how = if (best.source.startsWith(DampHeuristic.SOURCE)) "colour heuristic" else "surface model"
                    finding(
                        FindingType.DAMP_PATCH, best.score,
                        "Camera: possible damp$where ($how, not a diagnosis), score ${pct(best)}$inView", best,
                    )
                }
            }
        }
    }

    private fun finding(type: FindingType, confidence: Float?, note: String, d: Detection?): Finding {
        val (name, version) = d?.source?.split('/', limit = 2)?.let { it[0] to it.getOrNull(1) } ?: (null to null)
        return Finding(
            id = UUID.randomUUID().toString(),
            inspectionId = inspectionId,
            roomId = roomId,
            type = type,
            source = FindingSource.VISION,
            confidence = confidence,
            note = note,
            createdAt = System.currentTimeMillis(),
            modelName = name,
            modelVersion = version,
        )
    }

    private fun pct(d: Detection) = String.format(Locale.ROOT, "%.2f", d.score)
}
