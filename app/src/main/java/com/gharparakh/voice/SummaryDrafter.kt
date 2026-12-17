package com.gharparakh.voice

import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.Severity
import kotlinx.coroutines.CancellationException

/**
 * One finding as the summary sees it: structured fields only. Notes are left out on purpose,
 * because a voice finding's note is the raw transcript (ARCHITECTURE.md 5.5: "never raw transcripts").
 */
data class FindingFact(
    val type: FindingType,
    val roomCode: String,
    val source: FindingSource,
    val severity: Severity? = null,
    val surface: String? = null,
)

data class SummaryInput(
    val flatLabel: String,
    val rooms: List<RoomRef>,
    val findings: List<FindingFact>,
)

/** Matches report.json "summary": {text, language, draftedBy, confirmedByUser}. */
data class SummaryDraft(
    val text: String,
    val language: String,
    val draftedBy: String,
    val confirmedByUser: Boolean = false,
) {
    companion object {
        const val BY_TEMPLATE = "template"
        const val BY_LLM = "llm"
    }
}

/**
 * The fallback summary: fixed sentences filled from counts. Always available, always grounded.
 * Next steps are generic advice per defect type, written by us, never a diagnosis.
 */
object TemplateSummaryDrafter {

    fun draft(input: SummaryInput, language: String): SummaryDraft {
        val hi = language == "hi"
        val t = if (hi) HI else EN
        val sb = StringBuilder()
        sb.append(t.header).append("\n\n")
        if (input.findings.isEmpty()) {
            sb.append(t.noFindings.format(input.flatLabel))
            return SummaryDraft(sb.toString().trim(), if (hi) "hi" else "en", SummaryDraft.BY_TEMPLATE)
        }

        val byRoom = input.findings.groupBy { it.roomCode }
        sb.append(t.overview.format(input.flatLabel, input.findings.size, byRoom.size, input.rooms.size)).append('\n')
        for (room in input.rooms) {
            val list = byRoom[room.code] ?: continue
            val counts = FindingType.entries.mapNotNull { type ->
                list.count { it.type == type }.takeIf { it > 0 }?.let { "${t.type(type)} $it" }
            }
            sb.append("• ").append(room.name).append(": ").append(counts.joinToString(", ")).append('\n')
        }
        // Findings whose room is not in the list (should not happen, but never drop one silently).
        val orphan = input.findings.filter { f -> input.rooms.none { it.code == f.roomCode } }
        if (orphan.isNotEmpty()) sb.append("• ").append(t.otherRooms).append(": ").append(orphan.size).append('\n')

        val high = input.findings.count { it.severity == Severity.HIGH }
        val unrated = input.findings.count { it.severity == null }
        if (high > 0) sb.append(t.highCount.format(high)).append('\n')
        if (unrated > 0) sb.append(t.unrated.format(unrated)).append('\n')
        if (input.findings.any { it.source == FindingSource.VISION || it.source == FindingSource.TAP }) {
            sb.append(t.automatic).append('\n')
        }

        sb.append('\n').append(t.nextStepsHeading).append('\n')
        for (type in FindingType.entries) {
            if (input.findings.any { it.type == type }) sb.append("• ").append(t.nextStep(type)).append('\n')
        }
        return SummaryDraft(sb.toString().trim(), if (hi) "hi" else "en", SummaryDraft.BY_TEMPLATE)
    }

    /** The fact lines the LLM summary is grounded on: the same counts the template uses. */
    fun facts(input: SummaryInput): String = buildString {
        append("Flat: ").append(input.flatLabel).append('\n')
        append("Rooms inspected: ").append(input.rooms.size).append('\n')
        append("Findings: ").append(input.findings.size).append('\n')
        val byRoom = input.findings.groupBy { it.roomCode }
        for (room in input.rooms) {
            val list = byRoom[room.code] ?: continue
            for ((type, ofType) in list.groupBy { it.type }) {
                append("- ").append(room.name).append(": ").append(EN.type(type)).append(" x").append(ofType.size)
                ofType.mapNotNull { it.severity }.groupingBy { it }.eachCount().forEach { (s, n) ->
                    append(", severity ").append(s.name.lowercase()).append(" x").append(n)
                }
                ofType.mapNotNull { it.surface }.distinct().takeIf { it.isNotEmpty() }?.let { append(", on ").append(it.joinToString("/")) }
                append('\n')
            }
        }
    }

    internal class Texts(
        val header: String,
        val noFindings: String,
        val overview: String,
        val otherRooms: String,
        val highCount: String,
        val unrated: String,
        val automatic: String,
        val nextStepsHeading: String,
        private val types: Map<FindingType, String>,
        private val steps: Map<FindingType, String>,
    ) {
        fun type(t: FindingType) = types.getValue(t)
        fun nextStep(t: FindingType) = steps.getValue(t)
    }

    internal val EN = Texts(
        header = "Draft summary. This is a screening record, not an engineer's survey.",
        noFindings = "No findings were recorded for %s. This does not mean the flat has no defects; only the places checked are covered.",
        overview = "%s: %d finding(s) in %d of %d room(s).",
        otherRooms = "Other rooms",
        highCount = "%d finding(s) marked high severity by the inspector.",
        unrated = "%d finding(s) have no severity set yet.",
        automatic = "Findings from the camera or tap test are automatic screening results with the confidence shown, not confirmed defects.",
        nextStepsHeading = "Likely next steps:",
        types = mapOf(
            FindingType.CRACK to "crack",
            FindingType.HOLLOW_TILE to "hollow tile",
            FindingType.DAMP_PATCH to "damp patch",
            FindingType.UNEVEN_SURFACE to "uneven surface",
            FindingType.FINISH_DEFECT to "finish defect",
            FindingType.OTHER to "other",
        ),
        steps = mapOf(
            FindingType.CRACK to "Cracks: ask the builder to inspect and repair them; have a structural engineer look at any crack that is wide, long or growing.",
            FindingType.HOLLOW_TILE to "Hollow tiles: ask for the tiles to be re-fixed before handover, as hollow tiles can crack or come loose.",
            FindingType.DAMP_PATCH to "Damp patches: ask the builder to find and fix the water source before any repainting.",
            FindingType.UNEVEN_SURFACE to "Uneven surfaces: ask for the floor or wall to be re-levelled where it was marked.",
            FindingType.FINISH_DEFECT to "Finish defects: list them for touch-up work before handover.",
            FindingType.OTHER to "Other findings: describe each one to the builder and ask for a written response.",
        ),
    )

    internal val HI = Texts(
        header = "सारांश का मसौदा। यह जांच का रिकॉर्ड है, इंजीनियर का सर्वे नहीं।",
        noFindings = "%s में कोई खामी दर्ज नहीं हुई। इसका मतलब यह नहीं कि फ्लैट में कोई खामी नहीं है; केवल जांची गई जगहें शामिल हैं।",
        overview = "%s: %d खामी, %d कमरों में (कुल %d कमरे)।",
        otherRooms = "अन्य कमरे",
        highCount = "%d खामी को जांचकर्ता ने गंभीर बताया है।",
        unrated = "%d खामी की गंभीरता अभी तय नहीं है।",
        automatic = "कैमरा या टैप जांच के नतीजे स्वचालित अनुमान हैं, जिनका भरोसा स्तर दिखाया गया है; ये पक्की खामियां नहीं हैं।",
        nextStepsHeading = "संभावित अगले कदम:",
        types = mapOf(
            FindingType.CRACK to "दरार",
            FindingType.HOLLOW_TILE to "खोखली टाइल",
            FindingType.DAMP_PATCH to "सीलन जैसा धब्बा",
            FindingType.UNEVEN_SURFACE to "असमान सतह",
            FindingType.FINISH_DEFECT to "फ़िनिश की खामी",
            FindingType.OTHER to "अन्य",
        ),
        steps = mapOf(
            FindingType.CRACK to "दरारें: बिल्डर से जांच और मरम्मत करवाएं; चौड़ी, लंबी या बढ़ती दरार किसी स्ट्रक्चरल इंजीनियर को दिखाएं।",
            FindingType.HOLLOW_TILE to "खोखली टाइलें: हैंडओवर से पहले टाइलें दोबारा लगवाएं, क्योंकि खोखली टाइल टूट या उखड़ सकती है।",
            FindingType.DAMP_PATCH to "सीलन: पेंट से पहले बिल्डर से पानी का स्रोत ढूंढकर ठीक करवाएं।",
            FindingType.UNEVEN_SURFACE to "असमान सतह: चिह्नित जगह पर फर्श या दीवार को फिर से समतल करवाएं।",
            FindingType.FINISH_DEFECT to "फ़िनिश की खामियां: हैंडओवर से पहले टच-अप के लिए इनकी सूची दें।",
            FindingType.OTHER to "अन्य खामियां: हर एक बिल्डर को बताएं और लिखित जवाब मांगें।",
        ),
    )
}

/**
 * LLM summary, grounded only in [TemplateSummaryDrafter.facts]. The reply is checked: every number
 * in it (digits, and number words from two up) must appear in the facts. That catches most invented
 * counts, not all: "one"/"एक" are not checked, see [check]. The draft label is added by us,
 * not left to the model. Any failure returns the template draft instead.
 */
class LlmSummaryDrafter(private val engine: LlmEngine) {

    data class Result(val draft: SummaryDraft, val llmFailure: String? = null, val latencyMs: Double = 0.0)

    suspend fun draft(input: SummaryInput, language: String): Result {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000.0
        val template = TemplateSummaryDrafter.draft(input, language)
        if (input.findings.isEmpty()) return Result(template, "no findings to summarise", elapsed())

        val facts = TemplateSummaryDrafter.facts(input)
        val hi = language == "hi"
        val system = """
            You write a short, plain summary of a flat inspection for the flat buyer.
            Use ONLY the facts given. Do not add defects, causes, rooms, numbers or costs that are not in the facts.
            Write 2 to 4 sentences, then "Next steps:" with one short line per defect type.
            The inspection is a screening, not an engineer's survey. Do not diagnose.
            Write in ${if (hi) "Hindi (Devanagari script)" else "English"}. No markdown headings.
        """.trimIndent()
        val reply = try {
            engine.generate(system, "Facts:\n$facts\nSummary:", MAX_OUTPUT_TOKENS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Throwable, not Exception: a missing native library is an UnsatisfiedLinkError.
            return Result(template, "engine error: ${e.message ?: e::class.simpleName}", elapsed())
        }
        val body = clean(reply)
        val problem = check(body, facts)
        if (problem != null) return Result(template, problem, elapsed())
        val header = (if (hi) TemplateSummaryDrafter.HI else TemplateSummaryDrafter.EN).header
        return Result(SummaryDraft("$header\n\n$body", if (hi) "hi" else "en", SummaryDraft.BY_LLM), null, elapsed())
    }

    companion object {
        const val MAX_OUTPUT_TOKENS = 320

        fun clean(reply: String): String =
            reply.replace(Regex("(?s)<think>.*?</think>"), "").replace("**", "").trim()

        /** Null when the reply is usable; otherwise why it is not. */
        fun check(body: String, facts: String): String? {
            if (body.length < 20) return "summary too short"
            if (body.length > 2000) return "summary too long"
            val allowed = numbers(facts).toSet()
            val invented = numbers(body).firstOrNull { it !in allowed }
            return invented?.let { "summary has a number ($it) that is not in the findings" }
        }

        /**
         * Every number, with Devanagari digits read as ASCII so "३" counts as "3", and number words
         * from two to twenty in English and Hindi ("two cracks", "दो दरारें"). Summaries are written
         * in English or Devanagari, so romanised Hindi is not checked ("do" is also an English word).
         * "One" and "एक" are left out: they are mostly the article "a", and checking them would
         * reject most Hindi summaries. So a reply can still say "one" for a count that is wrong.
         */
        internal fun numbers(s: String): Sequence<String> {
            val digits = Regex("\\p{Nd}+").findAll(s).map { m -> m.value.map { Character.digit(it, 10) }.joinToString("") }
            val words = Regex("[\\p{L}\\p{M}]+").findAll(s.lowercase()).mapNotNull { NUMBER_WORDS[it.value]?.toString() }
            return digits + words
        }

        private val NUMBER_WORDS: Map<String, Int> = buildMap {
            listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
                "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
                .forEachIndexed { i, w -> put(w, i + 2) }
            listOf("दो", "तीन", "चार", "पाँच", "छह", "सात", "आठ", "नौ", "दस", "ग्यारह", "बारह",
                "तेरह", "चौदह", "पंद्रह", "सोलह", "सत्रह", "अठारह", "उन्नीस", "बीस")
                .forEachIndexed { i, w -> put(w, i + 2) }
            put("पांच", 5); put("छः", 6)
        }
    }
}
