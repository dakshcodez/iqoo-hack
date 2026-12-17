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

    /**
     * Finds [phrase] in [tokens]. A trailing `*` on the phrase lets its last word be a prefix
     * ("crack*" matches "cracks" and "cracked"). Returns the first hit or null.
     */
    fun find(tokens: List<String>, phrase: String): Hit? = findAll(tokens, phrase).firstOrNull()

    /** Every place [phrase] occurs in [tokens]. */
    fun findAll(tokens: List<String>, phrase: String): List<Hit> {
        val prefix = phrase.endsWith("*")
        val words = tokens(normalise(phrase.removeSuffix("*")))
        if (words.isEmpty() || words.size > tokens.size) return emptyList()
        val hits = mutableListOf<Hit>()
        for (i in 0..tokens.size - words.size) {
            var ok = true
            for (j in words.indices) {
                val t = tokens[i + j]
                val w = words[j]
                val last = j == words.lastIndex
                if (!(t == w || (last && prefix && t.startsWith(w)))) { ok = false; break }
            }
            if (ok) hits += Hit(phrase, i, i + words.size)
        }
        return hits
    }

    /** The earliest hit among [phrases], preferring the longest phrase at the same position. */
    fun findAny(tokens: List<String>, phrases: Collection<String>): Hit? =
        phrases.mapNotNull { find(tokens, it) }.minWithOrNull(compareBy<Hit> { it.start }.thenByDescending { it.end - it.start })
}
