package com.gharparakh.voice

import com.gharparakh.data.FindingType

/** Anything that turns a transcript into an intent. */
fun interface IntentParser {
    suspend fun parse(transcript: String, context: VoiceContext): ParseResult
}

/**
 * The fallback parser, built first (CLAUDE.md rule 4): glossary lookups, no model.
 * Commands win over defects ("crack ki photo lo" takes a photo), defects over a bare room
 * ("kitchen mein seelan" adds a finding in the kitchen), and a room on its own switches room.
 * When it is unsure which room is meant it says so instead of guessing.
 */
class KeywordParser : IntentParser {

    override suspend fun parse(transcript: String, context: VoiceContext): ParseResult = parseNow(transcript, context)

    fun parseNow(transcript: String, context: VoiceContext): ParseResult {
        val start = System.nanoTime()
        val result = parseInner(transcript, context)
        return result.copy(latencyMs = (System.nanoTime() - start) / 1_000_000.0)
    }

    /** The one room the transcript names explicitly, or null if none or more than one could be meant. */
    fun roomNamedIn(transcript: String, context: VoiceContext): String? =
        (resolveRoom(TextMatch.tokens(TextMatch.normalise(transcript)), context) as? RoomMatch.Found)?.code

    private fun parseInner(transcript: String, context: VoiceContext): ParseResult {
        val tokens = joinCompounds(TextMatch.tokens(TextMatch.normalise(transcript)))
        if (tokens.isEmpty()) return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.EMPTY)

        // Commands first.
        if (TextMatch.findAny(tokens, Glossary.finishInspection) != null) return ok(VoiceIntent.FinishInspection)
        if (TextMatch.findAny(tokens, Glossary.readSummary) != null) return ok(VoiceIntent.ReadSummary)
        if (TextMatch.findAny(tokens, Glossary.startTapMode) != null) return ok(VoiceIntent.StartTapMode)
        if (TextMatch.findAny(tokens, Glossary.capturePhoto) != null) return ok(VoiceIntent.CapturePhoto)

        val defects = defectsIn(tokens)
        val room = resolveRoom(tokens, context)

        if (defects.isEmpty()) {
            return when (room) {
                is RoomMatch.Found -> ok(VoiceIntent.SetRoom(room.code))
                is RoomMatch.Ambiguous -> ParseResult.none(ParserKind.KEYWORD, NoIntentReason.AMBIGUOUS_ROOM, room.codes)
                RoomMatch.Unknown -> ParseResult.none(ParserKind.KEYWORD, NoIntentReason.UNKNOWN_ROOM)
                RoomMatch.None -> ParseResult.none(ParserKind.KEYWORD, NoIntentReason.NOT_UNDERSTOOD)
            }
        }

        val live = defects.filterNot { it.negated }
        if (live.isEmpty()) return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.NEGATED)

        val roomCode = when (room) {
            is RoomMatch.Found -> room.code
            is RoomMatch.Ambiguous -> return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.AMBIGUOUS_ROOM, room.codes)
            RoomMatch.Unknown -> return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.UNKNOWN_ROOM)
            RoomMatch.None -> null
        }
        val types = live.map { it.type }.distinct()
        val intent = VoiceIntent.AddFinding(
            type = types.first(),
            note = transcript.trim().take(MAX_NOTE),
            roomCode = roomCode,
            surface = surfaceIn(tokens),
        )
        return ParseResult(intent, ParserKind.KEYWORD, alsoHeard = types.drop(1))
    }

    private fun ok(intent: VoiceIntent) = ParseResult(intent, ParserKind.KEYWORD)

    /** "split AC" is an air conditioner, not a split in the wall: join it into one token. */
    private fun joinCompounds(tokens: List<String>): List<String> {
        val out = ArrayList<String>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            if (tokens[i] == "split" && tokens.getOrNull(i + 1) in setOf("ac", "a.c", "एसी")) {
                out += "split-ac"; i += 2
            } else {
                out += tokens[i]; i++
            }
        }
        return out
    }

    private data class DefectHit(val type: FindingType, val negated: Boolean)

    /**
     * Every defect type heard, in [Glossary.defectPriority] order. A type counts as negated only
     * when every mention of it is negated ("switch board not working" still names a switch fault).
     */
    private fun defectsIn(tokens: List<String>): List<DefectHit> {
        fun hit(type: FindingType, phrases: List<String>): DefectHit? {
            val hits = phrases.flatMap { TextMatch.findAll(tokens, it) }
            if (hits.isEmpty()) return null
            return DefectHit(type, hits.all { isNegated(tokens, it) })
        }
        val out = Glossary.defectPriority.mapNotNull { (type, phrases) -> hit(type, phrases) }.toMutableList()
        // Leaks, damage words and stains take their type from what else is said (see the glossary).
        for (c in Glossary.contextualDefects) {
            val type = if (TextMatch.findAny(tokens, c.context) != null) c.withContext else c.otherwise
            hit(type, c.words)?.let { h ->
                val existing = out.indexOfFirst { it.type == type }
                if (existing < 0) out += h
                else if (out[existing].negated && !h.negated) out[existing] = h
            }
        }
        val order = Glossary.defectPriority.map { it.first }
        return out.sortedBy { order.indexOf(it.type) }
    }

    private fun isNegated(tokens: List<String>, hit: TextMatch.Hit): Boolean {
        // Phrases such as "level nahi" or "no earthing" carry their own negation and mean a defect.
        val phraseTokens = tokens.subList(hit.start, hit.end)
        if (phraseTokens.any { it in Glossary.negationAfter || it in Glossary.negationBefore }) return false
        val before = tokens.subList(maxOf(0, hit.start - 2), hit.start)
        if (before.any { it in Glossary.negationBefore }) return true
        val after = tokens.subList(hit.end, minOf(tokens.size, hit.end + 2))
        return after.any { it in Glossary.negationAfter }
    }

    private fun surfaceIn(tokens: List<String>): String? =
        Glossary.surfaces
            .mapNotNull { (label, phrases) -> TextMatch.findAny(tokens, phrases)?.let { label to it.start } }
            .minByOrNull { it.second }?.first

    private sealed interface RoomMatch {
        data class Found(val code: String) : RoomMatch
        data class Ambiguous(val codes: List<String>) : RoomMatch
        /** A room was named but this inspection has no such room. */
        data object Unknown : RoomMatch
        data object None : RoomMatch
    }

    private fun resolveRoom(tokens: List<String>, context: VoiceContext): RoomMatch {
        // 1. A room's own name or code, as the user typed it at setup ("Pooja room", "BR2").
        val direct = context.rooms
            .flatMap { r -> listOf(r.name, r.code).map { r to it } }
            .mapNotNull { (r, label) -> TextMatch.find(tokens, label)?.let { r to (it.end - it.start) } }
            .maxByOrNull { it.second }
        if (direct != null) return RoomMatch.Found(direct.first.code)
        // "br 2" spoken as two tokens.
        for (r in context.rooms) {
            val spaced = r.code.replace(Regex("(?<=[A-Za-z])(?=\\d)"), " ")
            if (spaced != r.code && TextMatch.find(tokens, spaced) != null) return RoomMatch.Found(r.code)
        }

        // 2. A kind of room from the glossary, with an optional number next to it. When several
        // kinds are named, the first in the sentence wins, skipping a starting point ("kitchen se
        // bedroom mein chalo" means the bedroom).
        val kinds = Glossary.roomKinds
            .mapNotNull { (prefix, phrases) -> TextMatch.findAny(tokens, phrases)?.let { Triple(prefix, phrases, it) } }
            .sortedBy { it.third.start }
        val target = kinds.firstOrNull { tokens.getOrNull(it.third.end) !in Glossary.fromWords } ?: kinds.firstOrNull()
        // "doosra kamra": a numbered room word with no kind means a numbered bedroom.
        val generic = if (target == null) TextMatch.findAny(tokens, Glossary.genericRoomWords)?.takeIf { numberNear(tokens, it) != null } else null
        val picked = target ?: generic?.let { Triple("BR", Glossary.genericRoomWords, it) }
        if (picked != null) {
            val (prefix, _, hit) = picked
            val number = numberNear(tokens, hit)
            val candidates = context.rooms.filter { roomHasPrefix(it.code, prefix) }
            if (candidates.isEmpty()) return RoomMatch.Unknown
            // A number only picks between numbered rooms: "kitchen ek crack" is not kitchen number one.
            if (number != null && candidates.any { r -> r.code.any(Char::isDigit) }) {
                val match = candidates.filter { it.code.endsWith(number.toString()) || it.name.contains(number.toString()) }
                return if (match.size == 1) RoomMatch.Found(match.first().code) else RoomMatch.Unknown
            }
            if (candidates.size == 1) return RoomMatch.Found(candidates.first().code)
            candidates.firstOrNull { it.code.equals(context.currentRoomCode, ignoreCase = true) }?.let { return RoomMatch.Found(it.code) }
            return RoomMatch.Ambiguous(candidates.map { it.code })
        }
        return RoomMatch.None
    }

    /** "BA1" is a bathroom, "BAL" is not. */
    private fun roomHasPrefix(code: String, prefix: String): Boolean {
        val c = code.uppercase()
        if (!c.startsWith(prefix)) return false
        val rest = c.removePrefix(prefix)
        return rest.isEmpty() || rest.all { it.isDigit() }
    }

    private fun numberNear(tokens: List<String>, hit: TextMatch.Hit): Int? {
        fun numberOf(t: String): Int? = t.toIntOrNull()?.takeIf { it in 1..9 } ?: Glossary.numberWords[t]
        tokens.getOrNull(hit.end)?.let(::numberOf)?.let { return it }
        // "bedroom number 2"
        if (tokens.getOrNull(hit.end) in setOf("number", "no", "नंबर")) tokens.getOrNull(hit.end + 1)?.let(::numberOf)?.let { return it }
        tokens.getOrNull(hit.start - 1)?.let(::numberOf)?.let { return it }
        return null
    }

    companion object {
        const val MAX_NOTE = 500
    }
}
