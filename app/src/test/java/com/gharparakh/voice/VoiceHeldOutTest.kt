package com.gharparakh.voice

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The keyword parser on the held-out sentences (app/src/androidTest/assets/voice/heldout.tsv).
 * Unlike [DefectCoverageTest], whose sentences the glossary was tuned on, these were labelled
 * before any parser ran on them, so the pass count is an honest coverage figure for sentences we
 * wrote ourselves. It is still not accuracy on recorded speech.
 *
 * Do not tune the glossary on these sentences: a sentence that a fix makes pass is no longer
 * held out. Fix misses by writing a fresh sentence of the same kind into DefectCoverageTest.
 */
class VoiceHeldOutTest {

    private val file = File("src/androidTest/assets/voice/heldout.tsv")
    private val cases = VoiceEval.parse(file.readText())
    private val parser = KeywordParser()

    @Test
    fun keywordParserOnHeldOutSentences() {
        val results = cases.map { it to VoiceEval.mismatch(it, parser.parseNow(it.utterance, VoiceEval.CONTEXT)) }
        val passed = results.count { it.second == null }
        println("VoiceHeldOutTest keyword parser: $passed / ${cases.size}")
        for ((lang, group) in results.groupBy { it.first.lang }) {
            println("  $lang: ${group.count { it.second == null }} / ${group.size}")
        }
        results.filter { it.second != null }.forEach { (c, why) -> println("  MISS [${c.lang}] '${c.utterance}': $why") }
        // A floor against regressions, set to the first measured count. Raise it only when a
        // change that was not tuned on these sentences lifts the count.
        assertTrue("$passed / ${cases.size}, below the recorded $KEYWORD_BASELINE", passed >= KEYWORD_BASELINE)
    }

    @Test
    fun theSetIsHeldOut() {
        assertTrue(cases.size >= 40)
        assertTrue(cases.map { it.utterance }.toSet().size == cases.size)
        assertTrue(cases.count { it.lang == "hi" } >= 10)
        val tuned = File("src/test/java/com/gharparakh/voice").listFiles()!!
            .filter { it.name != "VoiceHeldOutTest.kt" }
            .joinToString("\n") { it.readText() } + IntentPrompt.system(VoiceEval.CONTEXT)
        val leaked = cases.filter { tuned.contains("\"${it.utterance}\"", ignoreCase = true) }
        assertTrue("Also in tuned tests or the prompt: ${leaked.map { it.utterance }}", leaked.isEmpty())
    }

    companion object {
        const val KEYWORD_BASELINE = 38
    }
}
