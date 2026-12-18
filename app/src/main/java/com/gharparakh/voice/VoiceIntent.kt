package com.gharparakh.voice

import com.gharparakh.data.FindingType
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the inspector asked for, after parsing (ARCHITECTURE.md 5.5).
 * Rooms are referred to by their tag code (for example "BR2"), never by free text,
 * so an intent can only point at a room that exists in the open inspection.
 */
sealed interface VoiceIntent {
    /** A defect to record. [roomCode] null means the room the screen was opened for. */
    data class AddFinding(
        val type: FindingType,
        val note: String,
        val roomCode: String? = null,
        val surface: String? = null,
    ) : VoiceIntent

    data class SetRoom(val roomCode: String) : VoiceIntent
    data object StartTapMode : VoiceIntent
    data object CapturePhoto : VoiceIntent
    data object FinishInspection : VoiceIntent
    data object ReadSummary : VoiceIntent
}

/** Which parser produced an intent. Shown in the UI so a demo never hides the fallback. */
enum class ParserKind { KEYWORD, LLM }

/** A room the parser may refer to. */
data class RoomRef(val code: String, val name: String)

/** App state the parsers may use. Anything not in here or in the transcript is invented and rejected. */
data class VoiceContext(
    val rooms: List<RoomRef>,
    val currentRoomCode: String?,
    val allowedTypes: List<FindingType> = FindingType.entries,
) {
    fun room(code: String?): RoomRef? = code?.let { c -> rooms.firstOrNull { it.code.equals(c, ignoreCase = true) } }
}

/** Why no intent came out, so the UI can say something useful. */
enum class NoIntentReason {
    EMPTY, NOT_UNDERSTOOD, NEGATED, AMBIGUOUS_ROOM, UNKNOWN_ROOM,
    /** The user asked to take a finding back, which voice does not do. */
    UNDO,
}

/** Outcome of one parse. Exactly one of [intent] and [reason] is set. */
data class ParseResult(
    val intent: VoiceIntent?,
    val parser: ParserKind,
    val reason: NoIntentReason? = null,
    /** Other defect types heard in the same utterance, which the user may prefer. */
    val alsoHeard: List<FindingType> = emptyList(),
    /** Rooms that matched when the room was ambiguous, for example two bedrooms. */
    val roomCandidates: List<String> = emptyList(),
    val latencyMs: Double = 0.0,
    /** Set when the LLM was tried and the keyword parser answered instead. */
    val llmFailure: String? = null,
) {
    companion object {
        fun none(parser: ParserKind, reason: NoIntentReason, candidates: List<String> = emptyList()) =
            ParseResult(null, parser, reason, roomCandidates = candidates)
    }
}

/**
 * The JSON shape the LLM must produce. Flat on purpose: small models handle one object with
 * a fixed key set far better than nested or polymorphic JSON.
 *
 * `{"intent":"add_finding","type":"crack","note":"crack near window","room":"BR2","surface":"wall"}`
 */
@Serializable
data class IntentJson(
    val intent: String,
    val type: String? = null,
    val note: String? = null,
    val room: String? = null,
    val surface: String? = null,
)

object IntentNames {
    const val ADD_FINDING = "add_finding"
    const val SET_ROOM = "set_room"
    const val START_TAP_MODE = "start_tap_mode"
    const val CAPTURE_PHOTO = "capture_photo"
    const val FINISH_INSPECTION = "finish_inspection"
    const val READ_SUMMARY = "read_summary"
    /** The model's way to say it did not understand. Treated as a failure, so the keyword parser gets a go. */
    const val UNKNOWN = "unknown"

    val ALL = listOf(ADD_FINDING, SET_ROOM, START_TAP_MODE, CAPTURE_PHOTO, FINISH_INSPECTION, READ_SUMMARY, UNKNOWN)
}

/** Wire name of a finding type, as in report.json: "hollow_tile". */
val FindingType.wireName: String get() = name.lowercase()

fun findingTypeFromWire(s: String?): FindingType? =
    s?.trim()?.lowercase()?.replace(Regex("[\\s-]+"), "_")?.let { w -> FindingType.entries.firstOrNull { it.wireName == w } }

/** Serialises an intent back to the LLM JSON shape (used for few-shot examples and logs). */
fun VoiceIntent.toJson(): IntentJson = when (this) {
    is VoiceIntent.AddFinding -> IntentJson(IntentNames.ADD_FINDING, type.wireName, note, roomCode, surface)
    is VoiceIntent.SetRoom -> IntentJson(IntentNames.SET_ROOM, room = roomCode)
    VoiceIntent.StartTapMode -> IntentJson(IntentNames.START_TAP_MODE)
    VoiceIntent.CapturePhoto -> IntentJson(IntentNames.CAPTURE_PHOTO)
    VoiceIntent.FinishInspection -> IntentJson(IntentNames.FINISH_INSPECTION)
    VoiceIntent.ReadSummary -> IntentJson(IntentNames.READ_SUMMARY)
}

@OptIn(ExperimentalSerializationApi::class)
internal val intentJsonFormat = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    isLenient = true
    // Small models often leave a comma before the closing brace.
    allowTrailingComma = true
}
