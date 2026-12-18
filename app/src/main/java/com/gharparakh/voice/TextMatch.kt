package com.gharparakh.voice

import java.text.Normalizer
import java.util.Locale

/**
 * Text normalisation shared by the parsers. Speech engines spell Hindi inconsistently
 * (nukta or not, chandrabindu or anusvara), so both sides of every comparison go through [normalise].
 */
object TextMatch {

    private val nonWord = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /** Lowercase, NFC, nukta dropped, chandrabindu folded into anusvara, punctuation to single spaces. */
    fun normalise(s: String): String {
        val nfc = Normalizer.normalize(s, Normalizer.Form.NFC)
        // Decompose precomposed nukta letters (क़ ख़ ग़ ज़ ड़ ढ़ फ़ य़) then drop the nukta.
        val sb = StringBuilder(nfc.length)
        for (ch in Normalizer.normalize(nfc, Normalizer.Form.NFD)) {
            when (ch) {
                '़' -> Unit // nukta
                'ँ' -> sb.append('ं') // chandrabindu -> anusvara
                else -> sb.append(ch)
            }
        }
        return Normalizer.normalize(sb, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace(nonWord, " ")
            .trim()
    }

    fun tokens(normalised: String): List<String> = if (normalised.isEmpty()) emptyList() else normalised.split(' ')

    /** A phrase match: [start] and [end] are token indices in the normalised text, end exclusive. */
    data class Hit(val phrase: String, val start: Int, val end: Int)

    /** Most words allowed between the parts of a gapped phrase ("inspection .. khatam"). */
    const val MAX_GAP = 3

    /**
     * Finds [phrase] in [tokens]. A trailing `*` on a word lets it be a prefix ("crack*" matches
     * "cracks" and "cracked"). ` .. ` between two parts lets up to [MAX_GAP] words sit between them
     * ("inspection .. khatam" matches "inspection ko khatam"). With [fuzzy], longer Latin-script
     * words also match a near spelling (see [nearSpelling]). Returns the first hit or null.
     */
    fun find(tokens: List<String>, phrase: String, fuzzy: Boolean = false): Hit? = findAll(tokens, phrase, fuzzy).firstOrNull()

    /** Every place [phrase] occurs in [tokens]. */
    fun findAll(tokens: List<String>, phrase: String, fuzzy: Boolean = false): List<Hit> {
        val parts = phrase.split(" .. ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        val first = parts.map { part -> partWords(part) }
        if (first.any { it.first.isEmpty() }) return emptyList()
        val hits = mutableListOf<Hit>()
        for (i in tokens.indices) {
            var end = matchAt(tokens, i, first[0], fuzzy) ?: continue
            var ok = true
            for (k in 1 until first.size) {
                val next = (end..minOf(tokens.size - 1, end + MAX_GAP)).firstNotNullOfOrNull { j ->
                    matchAt(tokens, j, first[k], fuzzy)
                }
                if (next == null) { ok = false; break }
                end = next
            }
            if (ok) hits += Hit(phrase, i, end)
        }
        return hits
    }

    private fun partWords(part: String): Pair<List<String>, Boolean> {
        val prefix = part.endsWith("*")
        return tokens(normalise(part.removeSuffix("*"))) to prefix
    }

    /** The end index if [part] matches at [i], else null. */
    private fun matchAt(tokens: List<String>, i: Int, part: Pair<List<String>, Boolean>, fuzzy: Boolean): Int? {
        val (words, prefix) = part
        if (i + words.size > tokens.size) return null
        for (j in words.indices) {
            val t = tokens[i + j]
            val w = words[j]
            val last = j == words.lastIndex
            val exact = t == w || (last && prefix && t.startsWith(w))
            if (!exact && !(fuzzy && nearSpelling(t, w, last && prefix))) return null
        }
        return i + words.size
    }

    /** Real words one edit from a glossary word, which must not be read as it ("patch" is not "patchy"). */
    private val notNear = setOf(
        "patch", "patches", "point", "points", "raining", "spare", "detect", "detected", "loving", "summer",
        "slower", "stitch", "follow", "hallo", "hello",
        // Hindi words near defect words: a latch is not a crack (chatak*), a box not a stain (dhabba).
        "chatkani", "chatkanee", "chatkhani", "dabba", "dabbe", "dummy", "dummies",
    )

    private fun isLatin(s: String) = s.all { it in 'a'..'z' }

    /**
     * A spelling slip on a word of six letters or more: same first letter, one edit away (two from
     * nine letters). "hollo" and "hallow" for hollow, "seelun" for seelan, "efflorescense".
     * Shorter words are too easily another real word ("spare" for spark), so they need their own
     * glossary entries. With [prefix], the start of the token is compared ("hollo" in "holloww").
     */
    fun nearSpelling(token: String, word: String, prefix: Boolean = false): Boolean {
        if (token in notNear) return false
        if (word.length < 6 || token.length < 4 || token[0] != word[0] || !isLatin(token) || !isLatin(word)) return false
        val max = if (word.length >= 9) 2 else 1
        if (!prefix) return kotlin.math.abs(token.length - word.length) <= max && editDistance(token, word, max) <= max
        return (word.length - max..word.length + max).any { k ->
            k in 1..token.length && editDistance(token.take(k), word, max) <= max
        }
    }

    /** Optimal string alignment distance (a swap of two neighbours counts once), stopping early above [limit]. */
    fun editDistance(a: String, b: String, limit: Int = Int.MAX_VALUE): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
                d[i][j] = v
                rowMin = minOf(rowMin, v)
            }
            if (rowMin > limit) return limit + 1
        }
        return d[a.length][b.length]
    }

    /** The earliest hit among [phrases], preferring the longest phrase at the same position. */
    fun findAny(tokens: List<String>, phrases: Collection<String>, fuzzy: Boolean = false): Hit? =
        phrases.mapNotNull { find(tokens, it, fuzzy) }.minWithOrNull(compareBy<Hit> { it.start }.thenByDescending { it.end - it.start })
}
