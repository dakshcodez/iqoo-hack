package com.gharparakh.tap.android

import android.util.Log
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.MediaKind
import com.gharparakh.tap.TapEvent
import com.gharparakh.tap.TapResult
import com.gharparakh.tap.TapVerdict
import com.gharparakh.telemetry.LOG_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Saves a hollow or uncertain tap spot as a HOLLOW_TILE finding, with the tap's audio window as
 * WAV evidence. Confidence is p(hollow), the model probability for the reported class. Severity is
 * left for the user to set (the app never finalises it).
 */
class TapFindingWriter(
    private val findings: FindingRepository,
    private val media: MediaFileStore,
    private val inspectionId: String,
    private val roomId: String,
) : TapViewModel.TapFindingSink {

    override suspend fun save(result: TapResult, event: TapEvent, wavBytes: ByteArray): SaveOutcome {
        if (result.verdict == TapVerdict.SOLID) return SaveOutcome.FAILED
        return withContext(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val finding = Finding(
                id = id,
                inspectionId = inspectionId,
                roomId = roomId,
                type = FindingType.HOLLOW_TILE,
                source = FindingSource.TAP,
                confidence = result.pHollow.toFloat(),
                note = note(result),
                createdAt = System.currentTimeMillis(),
                modelName = event.modelName,
                modelVersion = event.modelVersion,
            )
            try {
                val audio = media.save(inspectionId, id, MediaKind.AUDIO, "wav", wavBytes)
                findings.add(finding, listOf(audio))
                SaveOutcome.SAVED
            } catch (e: IllegalStateException) {
                Log.w(LOG_TAG, "tap finding refused: ${e.message}")
                SaveOutcome.SIGNED
            } catch (e: Exception) {
                Log.w(LOG_TAG, "tap finding not saved", e)
                SaveOutcome.FAILED
            }
        }
    }

    private fun note(r: TapResult): String {
        val p = String.format(Locale.ROOT, "%.2f", r.pHollow)
        return when {
            r.verdict == TapVerdict.HOLLOW -> "Tap test: sounds hollow (p_hollow $p, ${r.tapCount} taps)"
            r.inconsistent -> "Tap test: taps disagreed, recheck by hand (median p_hollow $p, ${r.tapCount} taps)"
            else -> "Tap test: uncertain, recheck by hand (p_hollow $p, ${r.tapCount} taps)"
        }
    }
}
