package com.gharparakh.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMatchTest {

    private fun toks(s: String) = TextMatch.tokens(TextMatch.normalise(s))

    @Test fun gappedPhraseAllowsAFewWordsBetween() {
        val hit = TextMatch.find(toks("inspection ko khatam kar do"), "inspection .. khatam")
        assertNotNull(hit)
        assertEquals(0, hit!!.start)
        assertEquals(3, hit.end)
        assertNotNull(TextMatch.find(toks("inspection khatam"), "inspection .. khatam"))
        assertNull(TextMatch.find(toks("inspection of the kitchen and the bathroom khatam"), "inspection .. khatam"))
    }

    @Test fun nearSpellingOnlyForLongerWords() {
        assertTrue(TextMatch.nearSpelling("seelun", "seelan"))
        assertTrue(TextMatch.nearSpelling("efflorescense", "efflorescence"))
        assertTrue(TextMatch.nearSpelling("hollo", "hollow", prefix = true))
        assertFalse(TextMatch.nearSpelling("follow", "hollow", prefix = true)) // first letter differs
        assertFalse(TextMatch.nearSpelling("spare", "spark", prefix = true)) // five letters: too short
        assertFalse(TextMatch.nearSpelling("patch", "patchy")) // a real word, listed
        assertFalse(TextMatch.nearSpelling("सीलन", "सीलान")) // Latin script only
    }

    @Test fun fuzzyIsOptIn() {
        assertNull(TextMatch.find(toks("seelun hai"), "seelan"))
        assertNotNull(TextMatch.find(toks("seelun hai"), "seelan", fuzzy = true))
    }

    @Test fun editDistanceCountsASwapOnce() {
        assertEquals(1, TextMatch.editDistance("crakc", "crack"))
        assertEquals(2, TextMatch.editDistance("kitten", "sitting", limit = 1).coerceAtMost(2))
    }
}
