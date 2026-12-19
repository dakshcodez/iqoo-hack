package com.gharparakh.report

/**
 * A SHA-256 hash cut into groups of four hex digits, for showing two hashes side by side. Pure, so
 * the comparison the Verifier draws is tested on the JVM.
 */
object HashGroups {
    data class Group(val text: String, val matches: Boolean)

    const val SIZE = 4

    /** [hex] in groups of [SIZE], each marked whether [reference] has the same digits at the same place. */
    fun of(hex: String, reference: String?): List<Group> =
        hex.lowercase().chunked(SIZE).mapIndexed { i, g ->
            val other = reference?.lowercase()?.drop(i * SIZE)?.take(SIZE)
            Group(g, other == g)
        }

    /** How many groups differ between two hashes; a hash of different length counts every group. */
    fun differing(a: String, b: String): Int = of(a, b).count { !it.matches }
}
