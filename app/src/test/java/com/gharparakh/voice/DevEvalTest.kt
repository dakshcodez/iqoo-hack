package com.gharparakh.voice

import org.junit.Test

/**
 * Scores the keyword parser on voice/dev_v1.tsv, the set it is tuned on, and prints every
 * failing row (also to build/voice-eval/dev_v1.txt). Not a held-out measure: see BlindEvalTest.
 */
class DevEvalTest {

    @Test fun measureKeywordParserOnDevV1() {
        val rows = VoiceEvalSet.load("dev_v1")
        val parser = KeywordParser()
        val outcomes = rows.map { VoiceEvalSet.score(it, parser) }
        val text = VoiceEvalSet.summary("dev_v1", outcomes) +
            outcomes.filterNot { it.pass }.joinToString("") { o ->
                "  FAIL ${o.row.id} '${o.row.utterance}': expected ${o.row.intent} ${o.row.type} ${o.row.room} ${o.row.surface} ${o.row.reason}, got ${o.got}\n"
            }
        VoiceEvalSet.write("dev_v1", text)
    }
}
