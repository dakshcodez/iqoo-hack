package com.gharparakh.voice

/**
 * Checks what the LLM said against the schema and against what the app knows.
 * The model may only use values that are in the transcript or in [VoiceContext]: a room that is
 * not in this inspection, a type outside FindingType, or a note made of words the user never
 * said are all rejected (ARCHITECTURE.md 5.5).
 */
object IntentValidator {

    sealed interface Outcome {
        data class Valid(val intent: VoiceIntent) : Outcome
        data class Invalid(val reason: String) : Outcome
    }

    /** Share of note words that must also be in the transcript. Allows a joining word or two. */
    const val NOTE_GROUNDING = 0.6

    /**
     * Pulls the first JSON object out of a model reply (code fences, think tags and chatter are skipped).
     * An unclosed `<think>` means the reply was cut off while thinking: nothing after it is an answer.
     */
    fun extractJson(raw: String): String? {
        val cleaned = raw
            .replace(Regex("(?is)<think>.*?</think>"), " ")
            .replace(Regex("(?is)<think>.*"), " ")
        val start = cleaned.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until cleaned.length) {
            val c = cleaned[i]
            if (inString) {
                when {
                    escape -> escape = false
                    c == '\\' -> escape = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> if (--depth == 0) return cleaned.substring(start, i + 1)
            }
        }
        return null
    }

    /** Decodes and validates one model reply. */
    fun check(raw: String, transcript: String, context: VoiceContext): Outcome {
        val json = extractJson(raw) ?: return Outcome.Invalid("no JSON object in the reply")
        val parsed = try {
            intentJsonFormat.decodeFromString(IntentJson.serializer(), json)
        } catch (e: Exception) {
            return Outcome.Invalid("JSON does not match the schema: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        return validate(parsed, transcript, context)
    }

    fun validate(j: IntentJson, transcript: String, context: VoiceContext): Outcome {
        val tokens = TextMatch.tokens(TextMatch.normalise(transcript))
        return when (wireToken(j.intent)) {
            IntentNames.ADD_FINDING -> addFinding(j, transcript, tokens, context)
            IntentNames.SET_ROOM -> {
                val room = context.roomByLabel(j.room) ?: return Outcome.Invalid("room '${j.room}' is not in this inspection")
                if (!roomMentioned(room, tokens)) return Outcome.Invalid("room ${room.code} was not mentioned")
                Outcome.Valid(VoiceIntent.SetRoom(room.code))
            }
            IntentNames.START_TAP_MODE -> Outcome.Valid(VoiceIntent.StartTapMode)
            IntentNames.CAPTURE_PHOTO -> Outcome.Valid(VoiceIntent.CapturePhoto)
            IntentNames.FINISH_INSPECTION -> Outcome.Valid(VoiceIntent.FinishInspection)
            IntentNames.READ_SUMMARY -> Outcome.Valid(VoiceIntent.ReadSummary)
            IntentNames.UNKNOWN -> Outcome.Invalid("model did not understand")
            else -> Outcome.Invalid("unknown intent '${j.intent}'")
        }
    }

    private fun addFinding(j: IntentJson, transcript: String, tokens: List<String>, context: VoiceContext): Outcome {
        val type = findingTypeFromWire(j.type) ?: return Outcome.Invalid("type '${j.type}' is not a finding type")
        if (type !in context.allowedTypes) return Outcome.Invalid("type '${j.type}' is not allowed here")

        val note = j.note?.trim().orEmpty()
        if (note.isNotEmpty() && !grounded(note, tokens)) return Outcome.Invalid("note uses words that were not said")

        var roomCode: String? = null
        if (!absent(j.room)) {
            val room = context.roomByLabel(j.room) ?: return Outcome.Invalid("room '${j.room}' is not in this inspection")
            val isCurrent = room.code.equals(context.currentRoomCode, ignoreCase = true)
            if (!isCurrent && !roomMentioned(room, tokens)) return Outcome.Invalid("room ${room.code} was not mentioned")
            roomCode = room.code
        }

        // A surface the user did not name is dropped, not fatal: it is only a label.
        val surface = j.surface?.takeUnless(::absent)?.trim()?.lowercase()?.takeIf { s ->
            Glossary.surfaces.firstOrNull { it.first == s }?.let { (_, words) -> TextMatch.findAny(tokens, words) != null } == true
        }
        return Outcome.Valid(
            VoiceIntent.AddFinding(type, note.ifEmpty { transcript.trim() }.take(KeywordParser.MAX_NOTE), roomCode, surface),
        )
    }

    /** "Add Finding" and "add-finding" are how small models misspell "add_finding". */
    private fun wireToken(s: String): String = s.trim().lowercase().replace(Regex("[\\s-]+"), "_")

    /** Small models write "null" or "none" as a string instead of leaving the key out. */
    private fun absent(s: String?): Boolean = s.isNullOrBlank() || s.trim().lowercase() in setOf("null", "none", "n/a", "na", "-")

    private fun grounded(note: String, transcriptTokens: List<String>): Boolean {
        val words = TextMatch.tokens(TextMatch.normalise(note))
        if (words.isEmpty()) return true
        val said = transcriptTokens.toSet()
        return words.count { it in said }.toDouble() / words.size >= NOTE_GROUNDING
    }

    /** The room's name or code, or a glossary word for its kind, appears in the transcript. */
    fun roomMentioned(room: RoomRef, tokens: List<String>): Boolean {
        if (TextMatch.find(tokens, room.name) != null || TextMatch.find(tokens, room.code) != null) return true
        val code = room.code.uppercase()
        if (code.startsWith("BR") && TextMatch.findAny(tokens, Glossary.genericRoomWords) != null) return true
        return Glossary.roomKinds.any { (prefix, words) ->
            code.startsWith(prefix) && code.removePrefix(prefix).all(Char::isDigit) && TextMatch.findAny(tokens, words) != null
        }
    }
}

/** A room by code or by its display name, case-insensitive. */
fun VoiceContext.roomByLabel(label: String?): RoomRef? {
    val l = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return room(l) ?: rooms.firstOrNull { TextMatch.normalise(it.name) == TextMatch.normalise(l) }
}
