package com.gharparakh.report

/**
 * The Verifier's tamper test: changes exactly one character of report.json, in the Verifier's own
 * copy, so the audience can watch verification fail. The original file is never touched.
 */
object Tamper {

    /** [index] is the changed character's position in the decoded report text. */
    data class Edit(val reportBytes: ByteArray, val field: String, val before: Char, val after: Char, val index: Int)

    /** A few characters either side of the change, to show it in place. */
    data class Snippet(val prefix: String, val before: Char, val after: Char, val suffix: String)

    /** The changed character with up to [radius] characters of the edited text on each side, on one line. */
    fun snippet(edit: Edit, radius: Int = 16): Snippet {
        val text = edit.reportBytes.decodeToString()
        val i = edit.index.coerceIn(0, (text.length - 1).coerceAtLeast(0))
        fun flat(s: String) = s.replace(Regex("\\s+"), " ")
        return Snippet(
            prefix = flat(text.substring((i - radius).coerceAtLeast(0), i)),
            before = edit.before,
            after = edit.after,
            suffix = flat(text.substring((i + 1).coerceAtMost(text.length), (i + 1 + radius).coerceAtMost(text.length))),
        )
    }

    /** Changes the first letter or digit of the flat label, or failing that, of the start time. */
    fun changeOneCharacter(reportBytes: ByteArray): Edit? {
        val text = reportBytes.decodeToString()
        for (field in listOf("flatLabel", "startedAt")) {
            val valueStart = valueStart(text, field) ?: continue
            var i = valueStart
            while (i < text.length && text[i] != '"') {
                val c = text[i]
                if (c.isLetterOrDigit() && c.code < 128) {
                    val replacement = bump(c)
                    val changed = StringBuilder(text).apply { setCharAt(i, replacement) }.toString()
                    return Edit(changed.toByteArray(), field, c, replacement, i)
                }
                i++
            }
        }
        return null
    }

    private fun valueStart(text: String, field: String): Int? {
        val key = text.indexOf("\"$field\"").takeIf { it >= 0 } ?: return null
        val colon = text.indexOf(':', key).takeIf { it >= 0 } ?: return null
        val quote = text.indexOf('"', colon).takeIf { it >= 0 } ?: return null
        return quote + 1
    }

    private fun bump(c: Char): Char = when (c) {
        in '0'..'8', in 'a'..'y', in 'A'..'Y' -> c + 1
        '9' -> '0'
        'z' -> 'a'
        'Z' -> 'A'
        else -> c
    }
}
