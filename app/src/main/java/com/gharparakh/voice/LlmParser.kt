package com.gharparakh.voice

import kotlinx.coroutines.CancellationException

/**
 * A local language model. Implementations run fully on the phone; nothing here may touch
 * the network (CLAUDE.md rule 2). [generate] may load the model first, so callers keep it
 * off the main thread.
 */
interface LlmEngine {
    /** Short name for the UI and logs, for example "qwen3-0.6b-int4 (CPU)". */
    val label: String

    /** One stateless exchange: a fresh conversation with [system] as its instruction. */
    suspend fun generate(system: String, user: String, maxOutputTokens: Int): String
}

/**
 * Asks the LLM for one intent as JSON, validates it with [IntentValidator], retries once
 * with the validation error, then falls back to [fallback]. The fallback result carries the
 * LLM failure so the UI can show that the keyword parser answered.
 */
class LlmParser(
    private val engine: LlmEngine,
    private val fallback: KeywordParser = KeywordParser(),
    private val maxAttempts: Int = 2,
) : IntentParser {

    override suspend fun parse(transcript: String, context: VoiceContext): ParseResult {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000.0
        if (transcript.isBlank()) return ParseResult.none(ParserKind.LLM, NoIntentReason.EMPTY)

        // Some answers are settled by the words alone, and a model could only get them wrong:
        // "no crack here", "delete the last one", a room this flat does not have, or "bedroom"
        // with two bedrooms. The keyword parser answers these at once, without a 20 s generation.
        val kw = fallback.parseNow(transcript, context)
        if (kw.intent == null && kw.reason in SETTLED) return kw.copy(latencyMs = elapsed())

        val system = IntentPrompt.system(context)
        var user = IntentPrompt.user(transcript)
        var failure = "not tried"
        for (attempt in 1..maxAttempts) {
            val raw = try {
                engine.generate(system, user, IntentPrompt.MAX_OUTPUT_TOKENS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: a missing native library is an UnsatisfiedLinkError.
                failure = "engine error: ${e.message ?: e::class.simpleName}"
                break // a load or runtime failure will not fix itself on retry
            }
            when (val outcome = IntentValidator.check(raw, transcript, context)) {
                is IntentValidator.Outcome.Valid -> {
                    val mismatch = typeMismatch(outcome.intent, transcript, context)
                    if (mismatch == null) return ParseResult(groundRoom(outcome.intent, transcript, context), ParserKind.LLM, latencyMs = elapsed())
                    failure = mismatch
                    user = IntentPrompt.retry(transcript, mismatch)
                }
                is IntentValidator.Outcome.Invalid -> {
                    failure = outcome.reason
                    user = IntentPrompt.retry(transcript, outcome.reason)
                }
            }
        }
        return kw.copy(latencyMs = elapsed(), llmFailure = failure)
    }

    /**
     * The defect words are facts too: when the keyword parser hears defect words, the LLM's type
     * must be one of them ("seelan hai" coming back as a crack is rejected). When it hears none,
     * the LLM may still read a finding the glossary does not know.
     */
    private fun typeMismatch(intent: VoiceIntent, transcript: String, context: VoiceContext): String? {
        if (intent !is VoiceIntent.AddFinding) return null
        val parsed = fallback.parseNow(transcript, context)
        val kw = parsed.intent as? VoiceIntent.AddFinding ?: return null
        val heard = listOf(kw.type) + parsed.alsoHeard
        return if (intent.type in heard) null
        else "type '${intent.type.wireName}' does not match the defect words said (${heard.joinToString { it.wireName }})"
    }

    /**
     * Rooms are facts, not language: a room the user named outright ("kitchen wall") wins over
     * whatever the small model put in `room`, including leaving it out, which would otherwise
     * file the finding in the current room. Measured on the iQOO Z10: Qwen3-0.6B dropped "kitchen".
     */
    private companion object {
        val SETTLED = setOf(NoIntentReason.NEGATED, NoIntentReason.UNDO, NoIntentReason.UNKNOWN_ROOM, NoIntentReason.AMBIGUOUS_ROOM)
    }

    private fun groundRoom(intent: VoiceIntent, transcript: String, context: VoiceContext): VoiceIntent {
        if (intent !is VoiceIntent.AddFinding) return intent
        val named = fallback.roomNamedIn(transcript, context) ?: return intent
        return if (named.equals(intent.roomCode, ignoreCase = true)) intent else intent.copy(roomCode = named)
    }
}

/** The intent prompt. Kept short: a 0.6B model follows a few hard rules better than many soft ones. */
object IntentPrompt {
    const val MAX_OUTPUT_TOKENS = 96

    fun system(context: VoiceContext): String {
        val types = context.allowedTypes.joinToString(", ") { it.wireName }
        val rooms = context.rooms.joinToString("; ") { "${it.code} = ${it.name}" }
        val surfaces = Glossary.surfaces.joinToString(", ") { it.first }
        return """
            You turn one spoken command from a flat inspector into JSON. The speech may be English, Hindi or Hinglish.
            Reply with ONE JSON object and nothing else.
            Keys: intent, type, note, room, surface.
            intent is one of: add_finding, set_room, start_tap_mode, capture_photo, finish_inspection, read_summary, unknown.
            For add_finding: type is one of: $types. note copies the defect words the user said. room only if the user named a room. surface is one of $surfaces, only if said.
            Leaks at a tap or pipe, blocked drains, electrical faults and fittings that do not work are other. Water standing on a floor is uneven_surface. A leak or stain on a ceiling is damp_patch.
            For set_room: room is a room code.
            Room codes: $rooms. Current room: ${context.currentRoomCode ?: "none"}.
            Use only rooms from this list and only words the user said. If unsure, reply {"intent":"unknown"}.
            Examples:
            "crack in the wall near the window" -> {"intent":"add_finding","type":"crack","note":"crack in the wall near the window","surface":"wall"}
            "big crack on the kitchen wall" -> {"intent":"add_finding","type":"crack","note":"big crack on the kitchen wall","room":"KIT","surface":"wall"}
            "kitchen mein seelan hai" -> {"intent":"add_finding","type":"damp_patch","note":"seelan","room":"KIT"}
            "bathroom ka nal tapak raha hai" -> {"intent":"add_finding","type":"other","note":"nal tapak raha hai","room":"BA1"}
            "chhat se paani tapak raha hai" -> {"intent":"add_finding","type":"damp_patch","note":"chhat se paani tapak raha hai","surface":"ceiling"}
            "ab bedroom 2 mein chalo" -> {"intent":"set_room","room":"BR2"}
            "फोटो लो" -> {"intent":"capture_photo"}
        """.trimIndent()
    }

    fun user(transcript: String): String = "Speech: \"${transcript.trim()}\"\nJSON:"

    fun retry(transcript: String, reason: String): String =
        "Your last answer was rejected: $reason. Answer again with JSON only, using only the allowed values.\n" + user(transcript)

}
