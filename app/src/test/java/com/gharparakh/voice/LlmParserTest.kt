package com.gharparakh.voice

import com.gharparakh.data.FindingType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A scripted model: returns its replies in order and records the prompts it saw. */
class FakeLlm(vararg replies: String, private val error: Throwable? = null) : LlmEngine {
    private val queue = ArrayDeque(replies.toList())
    val prompts = mutableListOf<String>()
    override val label = "fake"
    override suspend fun generate(system: String, user: String, maxOutputTokens: Int): String {
        prompts += user
        error?.let { throw it }
        return queue.removeFirstOrNull() ?: error("no more scripted replies")
    }
}

class LlmParserTest {

    private val ctx = VoiceContext(
        rooms = listOf(RoomRef("KIT", "Kitchen"), RoomRef("BR1", "Bedroom 1"), RoomRef("BR2", "Bedroom 2")),
        currentRoomCode = "BR1",
    )

    @Test fun validReplyIsUsed() = runTest {
        val llm = FakeLlm("""{"intent":"add_finding","type":"damp_patch","note":"seelan","room":"KIT"}""")
        val r = LlmParser(llm).parse("kitchen mein seelan hai", ctx)
        assertEquals(ParserKind.LLM, r.parser)
        assertEquals(VoiceIntent.AddFinding(FindingType.DAMP_PATCH, "seelan", "KIT"), r.intent)
        assertNull(r.llmFailure)
        assertEquals(1, llm.prompts.size)
    }

    @Test fun aNamedRoomWinsWhenTheModelLeavesItOut() = runTest {
        // Reproduces Qwen3-0.6B on the iQOO Z10: "kitchen" was dropped and the finding went to the current room.
        val llm = FakeLlm("""{"intent":"add_finding","type":"crack","note":"crack on the kitchen wall near the window","surface":"wall"}""")
        val r = LlmParser(llm).parse("there is a big crack on the kitchen wall near the window", ctx)
        assertEquals(ParserKind.LLM, r.parser)
        assertEquals("KIT", (r.intent as VoiceIntent.AddFinding).roomCode)
    }

    @Test fun noRoomNamedKeepsTheModelsChoice() = runTest {
        val llm = FakeLlm("""{"intent":"add_finding","type":"crack","note":"crack near the window"}""")
        val r = LlmParser(llm).parse("crack near the window", ctx)
        assertNull((r.intent as VoiceIntent.AddFinding).roomCode)
    }

    @Test fun chatterAroundTheJsonIsTolerated() = runTest {
        val llm = FakeLlm("<think>\n</think>\nSure! ```json\n{\"intent\": \"capture_photo\"}\n```")
        assertEquals(VoiceIntent.CapturePhoto, LlmParser(llm).parse("photo lo", ctx).intent)
    }

    @Test fun invalidThenValidRetriesOnceWithTheReason() = runTest {
        val llm = FakeLlm(
            """{"intent":"add_finding","type":"mould","note":"seelan"}""",
            """{"intent":"add_finding","type":"damp_patch","note":"seelan"}""",
        )
        val r = LlmParser(llm).parse("yahan seelan hai", ctx)
        assertEquals(ParserKind.LLM, r.parser)
        assertEquals(FindingType.DAMP_PATCH, (r.intent as VoiceIntent.AddFinding).type)
        assertEquals(2, llm.prompts.size)
        assertTrue(llm.prompts[1].contains("rejected"))
        assertTrue(llm.prompts[1].contains("mould"))
    }

    @Test fun twoInvalidRepliesFallBackToKeywords() = runTest {
        val llm = FakeLlm("not json at all", """{"intent":"dance"}""")
        val r = LlmParser(llm).parse("deewar mein daraar hai", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertEquals(FindingType.CRACK, (r.intent as VoiceIntent.AddFinding).type)
        assertNotNull(r.llmFailure)
        assertEquals(2, llm.prompts.size)
    }

    @Test fun engineErrorFallsBackWithoutRetry() = runTest {
        val llm = FakeLlm(error = IllegalStateException("model not loaded"))
        val r = LlmParser(llm).parse("take a photo", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertEquals(VoiceIntent.CapturePhoto, r.intent)
        assertTrue(r.llmFailure!!.contains("model not loaded"))
        assertEquals(1, llm.prompts.size)
    }

    @Test fun aTypeThatContradictsTheWordsIsRetried() = runTest {
        val llm = FakeLlm(
            """{"intent":"add_finding","type":"crack","note":"seelan"}""",
            """{"intent":"add_finding","type":"damp_patch","note":"seelan"}""",
        )
        val r = LlmParser(llm).parse("yahan seelan hai", ctx)
        assertEquals(ParserKind.LLM, r.parser)
        assertEquals(FindingType.DAMP_PATCH, (r.intent as VoiceIntent.AddFinding).type)
        assertTrue(llm.prompts[1].contains("does not match"))
    }

    @Test fun aMissingNativeLibraryFallsBackToKeywords() = runTest {
        val llm = FakeLlm(error = UnsatisfiedLinkError("no litertlm_jni"))
        val r = LlmParser(llm).parse("deewar mein daraar hai", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertEquals(FindingType.CRACK, (r.intent as VoiceIntent.AddFinding).type)
    }

    @Test fun modelSayingUnknownFallsBack() = runTest {
        val llm = FakeLlm("""{"intent":"unknown"}""", """{"intent":"unknown"}""")
        val r = LlmParser(llm).parse("start tap mode", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertEquals(VoiceIntent.StartTapMode, r.intent)
    }

    @Test fun inventedRoomIsRejected() = runTest {
        val llm = FakeLlm(
            """{"intent":"set_room","room":"BR3"}""",
            """{"intent":"set_room","room":"Bedroom 3"}""",
        )
        val r = LlmParser(llm).parse("go to bedroom 3", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertNull(r.intent) // and the keyword parser says the room is not in this inspection
        assertEquals(NoIntentReason.UNKNOWN_ROOM, r.reason)
    }

    @Test fun settledAnswersNeverCallTheModel() = runTest {
        for ((said, reason) in listOf(
            "no crack in the kitchen" to NoIntentReason.NEGATED,
            "galti ho gayi crack wala hata do" to NoIntentReason.UNDO,
            "seelan in the pooja room" to NoIntentReason.UNKNOWN_ROOM,
            "crack in the guest room" to NoIntentReason.AMBIGUOUS_ROOM,
        )) {
            val llm = FakeLlm("""{"intent":"add_finding","type":"crack","note":"crack"}""")
            val r = LlmParser(llm).parse(said, ctx.copy(currentRoomCode = "KIT"))
            assertTrue("'$said' asked the model", llm.prompts.isEmpty())
            assertNull(r.intent)
            assertEquals("'$said'", reason, r.reason)
            assertEquals(ParserKind.KEYWORD, r.parser)
        }
    }

    @Test fun emptyTranscriptNeverCallsTheModel() = runTest {
        val llm = FakeLlm()
        val r = LlmParser(llm).parse("   ", ctx)
        assertNull(r.intent)
        assertEquals(NoIntentReason.EMPTY, r.reason)
        assertTrue(llm.prompts.isEmpty())
    }

    @Test fun aReplyCutOffWhileThinkingFallsBack() = runTest {
        // Ran out of tokens inside <think>: a JSON-looking guess in there is not an answer.
        val llm = FakeLlm(
            "<think>maybe {\"intent\":\"set_room\",\"room\":\"KIT\"} or",
            "<think>still thinking",
        )
        val r = LlmParser(llm).parse("nal tapak raha hai", ctx)
        assertEquals(ParserKind.KEYWORD, r.parser)
        assertEquals(FindingType.OTHER, (r.intent as VoiceIntent.AddFinding).type)
        assertTrue(r.llmFailure!!.contains("no JSON"))
    }

    @Test fun anInventedTypeIsRetriedThenTheKeywordTypeIsUsed() = runTest {
        val llm = FakeLlm(
            """{"intent":"add_finding","type":"plumbing","note":"nal tapak raha hai"}""",
            """{"intent":"add_finding","type":"leak","note":"nal tapak raha hai"}""",
        )
        val r = LlmParser(llm).parse("bathroom ka nal tapak raha hai", ctx.copy(rooms = ctx.rooms + RoomRef("BA1", "Bathroom 1")))
        assertEquals(ParserKind.KEYWORD, r.parser)
        val i = r.intent as VoiceIntent.AddFinding
        assertEquals(FindingType.OTHER, i.type)
        assertEquals("BA1", i.roomCode)
        assertTrue(llm.prompts[1].contains("plumbing"))
    }

    @Test fun fencedJsonWithTrailingExplanationIsUsed() = runTest {
        val llm = FakeLlm(
            "```json\n{\"intent\":\"add_finding\",\"type\":\"damp_patch\",\"note\":\"seelan\",}\n```\n" +
                "Note: I used {damp_patch} because seelan means damp.",
        )
        val r = LlmParser(llm).parse("yahan seelan hai", ctx)
        assertEquals(ParserKind.LLM, r.parser)
        assertEquals(FindingType.DAMP_PATCH, (r.intent as VoiceIntent.AddFinding).type)
    }

    @Test fun promptListsEverySurfaceTheValidatorAccepts() {
        val p = IntentPrompt.system(ctx)
        Glossary.surfaces.forEach { (label, _) -> assertTrue(label, p.contains(label)) }
    }

    @Test fun promptListsTheRoomsAndTypesOfThisInspection() {
        val p = IntentPrompt.system(ctx)
        assertTrue(p.contains("KIT = Kitchen"))
        assertTrue(p.contains("BR2 = Bedroom 2"))
        FindingType.entries.forEach { assertTrue(p.contains(it.wireName)) }
        assertTrue(p.contains("Current room: BR1"))
    }
}

class IntentValidatorTest {

    private val ctx = VoiceContext(
        rooms = listOf(RoomRef("KIT", "Kitchen"), RoomRef("BR1", "Bedroom 1"), RoomRef("BAL", "Balcony")),
        currentRoomCode = "BR1",
    )

    private fun check(json: String, transcript: String, c: VoiceContext = ctx) = IntentValidator.check(json, transcript, c)

    private fun valid(json: String, transcript: String, c: VoiceContext = ctx): VoiceIntent {
        val o = check(json, transcript, c)
        assertTrue("expected valid, got $o", o is IntentValidator.Outcome.Valid)
        return (o as IntentValidator.Outcome.Valid).intent
    }

    private fun invalid(json: String, transcript: String, c: VoiceContext = ctx): String {
        val o = check(json, transcript, c)
        assertTrue("expected invalid, got $o", o is IntentValidator.Outcome.Invalid)
        return (o as IntentValidator.Outcome.Invalid).reason
    }

    @Test fun extractsTheFirstBalancedObject() {
        assertEquals("""{"a":"}"}""", IntentValidator.extractJson("""x {"a":"}"} y {"b":1}"""))
        assertNull(IntentValidator.extractJson("no braces"))
        assertNull(IntentValidator.extractJson("""{"unterminated": """))
    }

    @Test fun everyCommandIntentDecodes() {
        assertEquals(VoiceIntent.StartTapMode, valid("""{"intent":"start_tap_mode"}""", "tap"))
        assertEquals(VoiceIntent.CapturePhoto, valid("""{"intent":"capture_photo"}""", "photo"))
        assertEquals(VoiceIntent.FinishInspection, valid("""{"intent":"finish_inspection"}""", "done"))
        assertEquals(VoiceIntent.ReadSummary, valid("""{"intent":"READ_SUMMARY"}""", "summary"))
    }

    @Test fun schemaErrors() {
        invalid("""{"type":"crack"}""", "crack") // intent missing
        invalid("""{"intent":"add_finding"}""", "crack") // type missing
        invalid("""{"intent":"add_finding","type":"leak"}""", "leak") // not a FindingType
        invalid("""{"intent":"fly"}""", "fly")
        invalid("""[1,2]""", "x")
    }

    @Test fun typeOutsideTheAllowedListIsRejected() {
        val c = ctx.copy(allowedTypes = listOf(FindingType.CRACK))
        invalid("""{"intent":"add_finding","type":"damp_patch"}""", "seelan", c)
    }

    @Test fun typeSpellingIsForgiving() {
        val i = valid("""{"intent":"add_finding","type":"Hollow Tile"}""", "tile khokhli") as VoiceIntent.AddFinding
        assertEquals(FindingType.HOLLOW_TILE, i.type)
        assertEquals("tile khokhli", i.note) // missing note -> transcript
    }

    @Test fun noteMustComeFromTheTranscript() {
        invalid("""{"intent":"add_finding","type":"crack","note":"structural failure of the beam"}""", "deewar mein daraar")
        valid("""{"intent":"add_finding","type":"crack","note":"daraar"}""", "deewar mein daraar")
    }

    @Test fun roomMustExistAndBeMentioned() {
        invalid("""{"intent":"set_room","room":"BR2"}""", "go to bedroom 2")
        invalid("""{"intent":"set_room","room":"KIT"}""", "go to the balcony") // exists, not said
        assertEquals(VoiceIntent.SetRoom("KIT"), valid("""{"intent":"set_room","room":"Kitchen"}""", "rasoi mein chalo"))
        assertEquals(VoiceIntent.SetRoom("BAL"), valid("""{"intent":"set_room","room":"bal"}""", "balcony"))
    }

    @Test fun currentRoomMayBeFilledInWithoutBeingSaid() {
        val i = valid("""{"intent":"add_finding","type":"crack","room":"BR1"}""", "crack here") as VoiceIntent.AddFinding
        assertEquals("BR1", i.roomCode)
        invalid("""{"intent":"add_finding","type":"crack","room":"KIT"}""", "crack here")
    }

    @Test fun unsaidSurfaceIsDropped() {
        val i = valid("""{"intent":"add_finding","type":"crack","surface":"ceiling"}""", "deewar mein crack") as VoiceIntent.AddFinding
        assertNull(i.surface)
        val j = valid("""{"intent":"add_finding","type":"crack","surface":"wall"}""", "deewar mein crack") as VoiceIntent.AddFinding
        assertEquals("wall", j.surface)
    }

    @Test fun thinkTagsAreSkippedEvenWithBracesInside() {
        val raw = "<think>The JSON should look like {\"intent\": ...}. Kitchen is KIT.</think>\n{\"intent\":\"capture_photo\"}"
        assertEquals("""{"intent":"capture_photo"}""", IntentValidator.extractJson(raw))
        assertEquals("""{"intent":"capture_photo"}""", IntentValidator.extractJson("<THINK></THINK>{\"intent\":\"capture_photo\"}"))
        assertNull(IntentValidator.extractJson("<think>{\"intent\":\"capture_photo\"}"))
    }

    @Test fun trailingCommaAndMisspelledNamesAreAccepted() {
        assertEquals(VoiceIntent.CapturePhoto, valid("""{"intent":"capture_photo",}""", "photo"))
        val i = valid("""{"intent":"Add Finding","type":"hollow-tile","note":"tile khokhli"}""", "tile khokhli") as VoiceIntent.AddFinding
        assertEquals(FindingType.HOLLOW_TILE, i.type)
        assertEquals(VoiceIntent.ReadSummary, valid("""{"intent":"read-summary"}""", "summary"))
    }

    @Test fun nullWrittenAsAStringMeansAbsent() {
        val i = valid("""{"intent":"add_finding","type":"crack","note":"crack","room":"null","surface":"none"}""", "crack here") as VoiceIntent.AddFinding
        assertNull(i.roomCode)
        assertNull(i.surface)
        invalid("""{"intent":"set_room","room":"none"}""", "go somewhere")
    }

    @Test fun invalidEnumValuesAreRejectedWithTheValueInTheReason() {
        assertTrue(invalid("""{"intent":"add_finding","type":"plumbing"}""", "nal tapak").contains("plumbing"))
        assertTrue(invalid("""{"intent":"report_defect","type":"crack"}""", "crack").contains("report_defect"))
        assertTrue(invalid("""{"intent":"add_finding","type":"crack","room":"Terrace"}""", "terrace crack").contains("Terrace"))
    }

    @Test fun newSurfacesAreKept() {
        val i = valid("""{"intent":"add_finding","type":"crack","note":"platform mein crack","surface":"platform"}""", "platform mein crack") as VoiceIntent.AddFinding
        assertEquals("platform", i.surface)
        val j = valid("""{"intent":"add_finding","type":"other","note":"railing hil rahi","surface":"railing"}""", "railing hil rahi") as VoiceIntent.AddFinding
        assertEquals("railing", j.surface)
    }

    @Test fun intentRoundTripsThroughJson() {
        val intent = VoiceIntent.AddFinding(FindingType.CRACK, "crack in kitchen", "KIT", "wall")
        val json = intentJsonFormat.encodeToString(IntentJson.serializer(), intent.toJson())
        assertEquals(intent, valid(json, "crack in kitchen wall"))
    }
}
