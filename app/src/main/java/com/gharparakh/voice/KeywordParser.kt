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
        (resolveRoom(TextMatch.tokens(TextMatch.normalise(transcript)), context, forFinding = true) as? RoomMatch.Found)?.code

    private fun parseInner(transcript: String, context: VoiceContext): ParseResult {
        val tokens = joinCompounds(TextMatch.tokens(TextMatch.normalise(transcript)))
        if (tokens.isEmpty()) return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.EMPTY)

        // Taking a finding back is not a voice command; never let its defect words add one.
        if (TextMatch.findAny(tokens, Glossary.undo) != null) return ParseResult.none(ParserKind.KEYWORD, NoIntentReason.UNDO)

        // Commands first.
        if (isFinish(tokens)) return ok(VoiceIntent.FinishInspection)
        if (TextMatch.findAny(tokens, Glossary.readSummary) != null) return ok(VoiceIntent.ReadSummary)
        if (TextMatch.findAny(tokens, Glossary.startTapMode) != null) return ok(VoiceIntent.StartTapMode)
        if (TextMatch.findAny(tokens, Glossary.capturePhoto) != null) return ok(VoiceIntent.CapturePhoto)

        val defects = defectsIn(tokens)
        val room = resolveRoom(tokens, context, forFinding = defects.isNotEmpty())

        if (defects.isEmpty()) {
            if (TextMatch.findAny(tokens, Glossary.startTapModeWeak) != null) return ok(VoiceIntent.StartTapMode)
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

    /**
     * Finishing is the one command that ends the walk-through, so its phrases must not fire when
     * they are denied ("inspection abhi poori nahi hui", "don't end the inspection") or are about one
     * room ("kitchen inspection done, now the bedroom").
     */
    private fun isFinish(tokens: List<String>): Boolean {
        val hits = Glossary.finishInspection.flatMap { TextMatch.findAll(tokens, it) }
        return hits.any { h ->
            val around = tokens.subList(maxOf(0, h.start - 2), minOf(tokens.size, h.end + 2))
            val denied = around.any { it in Glossary.negationBefore || it in Glossary.negationAfter }
            val aboutRoom = Glossary.roomKinds.any { (_, phrases) ->
                phrases.any { p -> TextMatch.findAll(tokens, p).any { it.end == h.start } }
            }
            !denied && !aboutRoom
        }
    }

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
        fun hitsOf(phrases: List<String>) = phrases.flatMap { TextMatch.findAll(tokens, it, fuzzy = true) }
        fun add(out: MutableList<DefectHit>, h: DefectHit) {
            val existing = out.indexOfFirst { it.type == h.type }
            if (existing < 0) out += h
            else if (out[existing].negated && !h.negated) out[existing] = h
        }
        val out = mutableListOf<DefectHit>()
        for ((type, phrases) in Glossary.defectPriority) {
            val hits = hitsOf(phrases)
            if (hits.isNotEmpty()) out += DefectHit(type, hits.all { isNegated(tokens, it) })
        }
        // Leaks, damage words and stains take their type from the nearest thing they are said about.
        for (c in Glossary.contextualDefects) {
            for (h in hitsOf(c.words)) {
                val type = c.anchors
                    .mapNotNull { (words, type) -> hitsOf(words).minOfOrNull { distance(it, h) }?.let { type to it } }
                    .minByOrNull { it.second }?.first ?: c.otherwise
                add(out, DefectHit(type, isNegated(tokens, h)))
            }
        }
        // "Problem" or "missing" adds nothing when a specific defect is named too.
        val generic = hitsOf(Glossary.otherGeneric)
        val otherIndex = out.indexOfFirst { it.type == FindingType.OTHER }
        if (otherIndex >= 0 && out.any { it.type != FindingType.OTHER && !it.negated }) {
            val specificOther = hitsOf(Glossary.defectPriority.first { it.first == FindingType.OTHER }.second)
                .filter { h -> generic.none { it.start == h.start } }
            val fromContext = Glossary.contextualDefects.any { c -> hitsOf(c.words).isNotEmpty() }
            if (specificOther.isEmpty() && !fromContext) out.removeAt(otherIndex)
        }
        // A fitting said with a negation and no defect word: "pankha nahi chal raha", "no light here".
        // The negation must be next to the fitting, and "fine" or "theek" means it works.
        if (out.isEmpty() && tokens.none { it in Glossary.okWords }) {
            val near = Glossary.fittings.flatMap { TextMatch.findAll(tokens, it, fuzzy = true) }.any { f ->
                tokens.subList(maxOf(0, f.start - 2), minOf(tokens.size, f.end + 3))
                    .any { it in Glossary.negationBefore || it in Glossary.negationAfter }
            }
            if (near) out += DefectHit(FindingType.OTHER, negated = false)
        }
        val order = Glossary.defectPriority.map { it.first }
        return out.sortedBy { order.indexOf(it.type) }
    }

    private fun distance(a: TextMatch.Hit, b: TextMatch.Hit): Int = when {
        a.end <= b.start -> b.start - a.end
        b.end <= a.start -> a.start - b.end
        else -> 0
    }

    private fun isNegated(tokens: List<String>, hit: TextMatch.Hit): Boolean {
        // Phrases such as "level nahi" or "no earthing" carry their own negation and mean a defect.
        val phraseTokens = tokens.subList(hit.start, hit.end)
        if (phraseTokens.any { it in Glossary.negationAfter || it in Glossary.negationBefore }) return false
        // Look back to the start of the clause: "no cracks but the paint is peeling" negates only the cracks.
        val from = maxOf(0, hit.start - Glossary.NEGATION_REACH)
        val clause = tokens.subList(from, hit.start).let { b -> b.indexOfLast { it in Glossary.clauseBreaks } + 1 + from }
        for (i in clause until hit.start) {
            val word = tokens[i]
            if (word !in Glossary.negationBefore) continue
            // "no, it's a crack": "no" answers something and a new statement starts.
            if (tokens.getOrNull(i + 1) in Glossary.interjectionFollowers) continue
            // The "t" of "isn't" or "don't" arrives as its own word and does not count as distance.
            val gap = tokens.subList(i + 1, hit.start).filter { it != "t" }
            // Close by, it negates the defect ("no crack", "isn't a crack"). Further back only through
            // "any" or a seeing word ("I don't see any crack"); "don't miss this crack" reports one.
            if (gap.size < Glossary.NEAR_NEGATION) return true
            if (word != "never" && TextMatch.findAny(gap, Glossary.negationCarriers) != null) return true
        }
        val after = tokens.subList(hit.end, minOf(tokens.size, hit.end + 2))
        return after.any { it in Glossary.negationAfter }
    }

    private fun surfaceIn(tokens: List<String>): String? =
        Glossary.surfaces
            .mapNotNull { (label, phrases) -> TextMatch.findAny(tokens, phrases, fuzzy = true)?.let { label to it.start } }
            .minByOrNull { it.second }?.first

    private sealed interface RoomMatch {
        data class Found(val code: String) : RoomMatch
        data class Ambiguous(val codes: List<String>) : RoomMatch
        /** A room was named but this inspection has no such room. */
        data object Unknown : RoomMatch
        data object None : RoomMatch
    }

    private fun resolveRoom(tokens: List<String>, context: VoiceContext, forFinding: Boolean): RoomMatch {
        // 1. A room's own name or code, as the user typed it at setup ("Pooja room", "BR2").
        val directHits = context.rooms
            .flatMap { r -> listOf(r.name, r.code).map { r to it } }
            .mapNotNull { (r, label) -> TextMatch.find(tokens, label)?.let { r to it } }
        // "kitchen is done, let's go to the bathroom": the room being left is not the target.
        val direct = (directHits.filterNot { isStartingPoint(tokens, it.second) }.ifEmpty { directHits })
            .maxByOrNull { it.second.end - it.second.start }
        // A room being left still counts when no other room is named after it.
        if (direct != null && (!isStartingPoint(tokens, direct.second) || kindNamedAfter(tokens, direct.second) == null)) {
            return RoomMatch.Found(direct.first.code)
        }
        // "br 2" spoken as two tokens.
        for (r in context.rooms) {
            val spaced = r.code.replace(Regex("(?<=[A-Za-z])(?=\\d)"), " ")
            if (spaced != r.code && TextMatch.find(tokens, spaced) != null) return RoomMatch.Found(r.code)
        }

        // 2. A kind of room from the glossary, with an optional number next to it. When several
        // kinds are named, the first in the sentence wins, skipping a starting point ("kitchen se
        // bedroom mein chalo" means the bedroom).
        val kinds = Glossary.roomKinds
            .mapNotNull { (prefix, phrases) -> TextMatch.findAny(tokens, phrases, fuzzy = true)?.let { Triple(prefix, phrases, it) } }
            .sortedWith(compareBy<Triple<String, List<String>, TextMatch.Hit>> { it.third.start }.thenByDescending { it.third.end - it.third.start })
            // "utility balcony" is the balcony, not also a utility room.
            .let { ks -> ks.filterNot { k -> ks.any { o -> o !== k && o.third.start <= k.third.start && o.third.end >= k.third.end && (o.third.end - o.third.start) > (k.third.end - k.third.start) } } }
        val target = kinds.firstOrNull { !isStartingPoint(tokens, it.third) } ?: kinds.firstOrNull()
        // "doosra kamra": a numbered room word with no kind means a numbered bedroom.
        val generic = if (target == null) TextMatch.findAny(tokens, Glossary.genericRoomWords)?.takeIf { numberNear(tokens, it, forFinding) != null } else null
        val picked = target ?: generic?.let { Triple("BR", Glossary.genericRoomWords, it) }
        if (picked != null) {
            val (prefix, _, hit) = picked
            val number = numberNear(tokens, hit, forFinding)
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

    private fun kindNamedAfter(tokens: List<String>, hit: TextMatch.Hit): TextMatch.Hit? =
        Glossary.roomKinds.mapNotNull { (_, phrases) -> TextMatch.findAny(tokens, phrases, fuzzy = true) }
            .firstOrNull { it.start >= hit.end }

    /** "kitchen se ...", "kitchen ho gaya, ab ...", "bedroom 1 is done, now ...": a room being left. */
    private fun isStartingPoint(tokens: List<String>, hit: TextMatch.Hit): Boolean {
        if (tokens.getOrNull(hit.end) in Glossary.fromWords) return true
        // "bedroom 1 is done", "kitchen ka kaam ho gaya": only a number and filler words in between.
        var i = hit.end
        while (i < tokens.size && i < hit.end + 4 &&
            (tokens[i] in Glossary.roomDoneFillers || tokens[i].toIntOrNull() != null || tokens[i] in Glossary.numberWords)
        ) i++
        return Glossary.roomDoneWords.any { p -> TextMatch.findAll(tokens, p).any { it.start == i } }
    }

    /** "BA1" is a bathroom, "BAL" is not. */
    private fun roomHasPrefix(code: String, prefix: String): Boolean {
        val c = code.uppercase()
        if (!c.startsWith(prefix)) return false
        val rest = c.removePrefix(prefix)
        return rest.isEmpty() || rest.all { it.isDigit() }
    }

    private fun numberNear(tokens: List<String>, hit: TextMatch.Hit, forFinding: Boolean): Int? {
        fun numberOf(t: String): Int? = t.toIntOrNull()?.takeIf { it in 1..9 } ?: Glossary.numberWords[t]
        tokens.getOrNull(hit.end)?.let(::numberOf)?.let { return it }
        // "bedroom too" is how a recogniser may write "bedroom two". In a finding that ends on it
        // ("crack in the bedroom too") it means "also"; with words after it ("bedroom too mein") or
        // as a room change it is the number.
        if (tokens.getOrNull(hit.end) in Glossary.soundsLikeTwo) {
            val next = tokens.getOrNull(hit.end + 1)
            if (!forFinding || (next != null && next !in Glossary.clauseBreaks)) return 2
        }
        // "bedroom number 2"
        if (tokens.getOrNull(hit.end) in setOf("number", "no", "नंबर")) tokens.getOrNull(hit.end + 1)?.let(::numberOf)?.let { return it }
        tokens.getOrNull(hit.start - 1)?.let(::numberOf)?.let { return it }
        // "ek number bedroom", "दो नंबर बेडरूम"
        if (tokens.getOrNull(hit.start - 1) in setOf("number", "no", "नंबर")) tokens.getOrNull(hit.start - 2)?.let(::numberOf)?.let { return it }
        return null
    }

    companion object {
        const val MAX_NOTE = 500
    }
}
