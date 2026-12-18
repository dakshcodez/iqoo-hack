package com.gharparakh.voice

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.voice.android.LiteRtLmEngine
import com.gharparakh.voice.android.ModelPackChecker
import com.gharparakh.voice.android.ModelPackStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The LLM parser (Qwen3-0.6B on the phone's CPU) on the held-out sentences, the same file and
 * scoring as the JVM VoiceHeldOutTest. A measurement, not a pass/fail gate: it writes one TSV row per
 * sentence to Android/data/com.gharparakh/files/voice-eval/ and logs each under the GharParakh tag.
 * About 25 s a sentence on the Galaxy F34, so the whole set takes 20 to 40 minutes.
 *
 * Needs the Qwen3 pack in Android/data/com.gharparakh/files/models/ and is skipped without it.
 * Do NOT run it with `connectedAndroidTest`: that uninstalls the app afterwards, which deletes the
 * 343 MB pack. Install and run it by hand:
 *
 * ```
 * ./gradlew installDebug installDebugAndroidTest
 * adb shell am instrument -w -e class com.gharparakh.voice.VoiceHeldOutLlmTest \
 *     com.gharparakh.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * Add `-e limit 5` to try the first few sentences only.
 */
@RunWith(AndroidJUnit4::class)
class VoiceHeldOutLlmTest {

    @Test
    fun llmParserOnHeldOutSentences() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val pack = ModelPackChecker.check(app)
        assumeTrue("Qwen3 pack not ready: $pack", pack is ModelPackStatus.Ready)
        val file = (pack as ModelPackStatus.Ready).file

        val all = instrumentation.context.assets.open("voice/heldout.tsv").bufferedReader().use { VoiceEval.parse(it.readText()) }
        val limit = InstrumentationRegistry.getArguments().getString("limit")?.toIntOrNull() ?: all.size
        val cases = all.take(limit)

        val engine = LiteRtLmEngine(file, app.cacheDir)
        val parser = LlmParser(engine)
        val out = File(app.getExternalFilesDir("voice-eval"), "heldout-llm-${System.currentTimeMillis()}.tsv")
        val rows = mutableListOf("lang\tutterance\texpect\tgot\tanswered_by\tllm_failure\tms\tverdict")
        var correct = 0
        var llmAnswered = 0
        try {
            runBlocking { engine.warmUp() }
            Log.i(LOG_TAG, "voice eval: model loaded in ${engine.lastLoadMs} ms, ${cases.size} sentences")
            for (c in cases) {
                val r = runBlocking { parser.parse(c.utterance, VoiceEval.CONTEXT) }
                val miss = VoiceEval.mismatch(c, r)
                if (miss == null) correct++
                if (r.llmFailure == null) llmAnswered++
                val expect = listOfNotNull(c.expect, c.type, c.room, c.surface).joinToString(" ")
                val row = listOf(
                    c.lang, c.utterance, expect, VoiceEval.describe(r), r.parser.name,
                    r.llmFailure.orEmpty().replace('\t', ' ').replace('\n', ' '), "%.0f".format(r.latencyMs), miss ?: "ok",
                ).joinToString("\t")
                rows += row
                Log.i(LOG_TAG, "voice eval: $row")
                out.writeText(rows.joinToString("\n", postfix = "\n"))
            }
        } finally {
            engine.close()
        }
        Log.i(LOG_TAG, "voice eval: $correct / ${cases.size} correct, LLM answered $llmAnswered, written to ${out.absolutePath}")
        assertTrue(cases.isNotEmpty())
    }
}
