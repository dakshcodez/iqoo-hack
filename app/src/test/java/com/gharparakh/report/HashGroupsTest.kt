package com.gharparakh.report

import com.gharparakh.data.Hashing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HashGroupsTest {
    private val a = Hashing.sha256Hex("Flat 4B".toByteArray())
    private val b = Hashing.sha256Hex("Flat 4C".toByteArray())

    @Test
    fun aHashSplitsIntoSixteenGroupsOfFour() {
        val groups = HashGroups.of(a, a)
        assertEquals(16, groups.size)
        assertTrue(groups.all { it.text.length == 4 && it.matches })
        assertEquals(a, groups.joinToString("") { it.text })
    }

    @Test
    fun oneChangedCharacterChangesMostGroups() {
        // Not a fixed number: whatever SHA-256 gives, the comparison must count it exactly.
        val expected = a.chunked(4).zip(b.chunked(4)).count { (x, y) -> x != y }
        assertEquals(expected, HashGroups.differing(a, b))
        assertTrue(expected > 8)
    }

    @Test
    fun noReferenceOrADifferentCaseIsHandled() {
        assertTrue(HashGroups.of(a, null).none { it.matches })
        assertEquals(0, HashGroups.differing(a, a.uppercase()))
        assertEquals(16, HashGroups.differing(a, ""))
    }
}
