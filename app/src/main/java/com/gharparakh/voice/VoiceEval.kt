package com.gharparakh.voice

/**
 * Scores parsers against the held-out sentence set (app/src/androidTest/assets/voice/heldout.tsv).
 * The JVM test runs the keyword parser over it; the instrumented test runs the LLM on a phone.
 * Both share this scoring so their numbers can be compared. Not used by the app itself.
 */
object VoiceEval {

    /** The flat the set was labelled against. */
    val CONTEXT = VoiceContext(
        rooms = listOf(
            RoomRef("LIV", "Living room"),
            RoomRef("KIT", "Kitchen"),
            RoomRef("BR1", "Bedroom 1"),
            RoomRef("BR2", "Bedroom 2"),
            RoomRef("BA1", "Bathroom 1"),
            RoomRef("BAL", "Balcony"),
        ),
        currentRoomCode = "LIV",
    )

    /** One labelled sentence. [expect] is an intent wire name or `none:REASON`. */
    data class Case(
        val lang: String,
        val utterance: String,
        val expect: String,
        val type: String?,
        val room: String?,
        val surface: String?,
    )

    fun parse(tsv: String): List<Case> = tsv.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("lang\t") }
        .map { line ->
            val c = line.split('\t')
            require(c.size == 6) { "expected 6 columns: $line" }
            fun opt(s: String) = s.trim().takeUnless { it == "-" || it.isEmpty() }
            Case(c[0].trim(), c[1].trim(), c[2].trim(), opt(c[3]), opt(c[4]), opt(c[5]))
        }
        .toList()

    /**
     * Null when [result] is what [case] expects, else what differs. A finding's room is compared as
     * the room it lands in (no room named means the current one). The surface is scored only when
     * the sentence is labelled with one.
     */
    fun mismatch(case: Case, result: ParseResult): String? {
        if (case.expect.startsWith("none:")) {
            val reason = case.expect.removePrefix("none:")
            return if (result.intent == null && result.reason?.name == reason) null
            else "expected no intent ($reason), got ${describe(result)}"
        }
        val intent = result.intent ?: return "expected ${case.expect}, got no intent (${result.reason})"
        val json = intent.toJson()
        if (json.intent != case.expect) return "expected ${case.expect}, got ${describe(result)}"
        return when (intent) {
            is VoiceIntent.AddFinding -> {
                val landed = intent.roomCode ?: CONTEXT.currentRoomCode
                val wanted = case.room ?: CONTEXT.currentRoomCode
                when {
                    intent.type.wireName != case.type -> "type ${intent.type.wireName}, expected ${case.type}"
                    !landed.equals(wanted, ignoreCase = true) -> "room $landed, expected $wanted"
                    case.surface != null && intent.surface != case.surface -> "surface ${intent.surface}, expected ${case.surface}"
                    else -> null
                }
            }
            is VoiceIntent.SetRoom ->
                if (intent.roomCode.equals(case.room, ignoreCase = true)) null else "room ${intent.roomCode}, expected ${case.room}"
            else -> null
        }
    }

    fun describe(result: ParseResult): String =
        result.intent?.toJson()?.let { j -> listOfNotNull(j.intent, j.type, j.room, j.surface).joinToString(" ") }
            ?: "no intent (${result.reason})"
}
