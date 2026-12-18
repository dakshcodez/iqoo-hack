package com.gharparakh.voice

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Scores the keyword parser on the frozen blind set, voice/blind_v1.tsv. The set was written by
 * the team before the parser changes it measures; it is not real user speech.
 *
 * Only totals are printed (to build/voice-eval/blind_v1.txt), never the failing rows, so the
 * parser is not tuned against it. Tune on voice/dev_v1.tsv (DevEvalTest) instead.
 * There is no pass threshold: this is a measurement, not a gate.
 */
class BlindEvalTest {

    @Test fun measureKeywordParserOnBlindV1() {
        val rows = VoiceEvalSet.load("blind_v1")
        assertTrue("blind_v1 has ${rows.size} rows", rows.size >= 150)
        assertTrue("ids are unique", rows.map { it.id }.toSet().size == rows.size)
        val parser = KeywordParser()
        val outcomes = rows.map { VoiceEvalSet.score(it, parser) }
        VoiceEvalSet.write("blind_v1", VoiceEvalSet.summary("blind_v1", outcomes))
    }
}
