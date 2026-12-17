package com.gharparakh.voice

import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.Severity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryDrafterTest {

    private val rooms = listOf(RoomRef("KIT", "Kitchen"), RoomRef("BR1", "Bedroom 1"), RoomRef("BA1", "Bathroom 1"))
    private val input = SummaryInput(
        flatLabel = "Tower B, 1204",
        rooms = rooms,
        findings = listOf(
            FindingFact(FindingType.DAMP_PATCH, "KIT", FindingSource.VOICE, Severity.HIGH, "wall"),
            FindingFact(FindingType.DAMP_PATCH, "KIT", FindingSource.VISION),
            FindingFact(FindingType.CRACK, "KIT", FindingSource.VOICE, Severity.LOW),
            FindingFact(FindingType.HOLLOW_TILE, "BR1", FindingSource.TAP),
        ),
    )

    @Test fun englishTemplateCountsPerRoom() {
        val d = TemplateSummaryDrafter.draft(input, "en")
        assertEquals("template", d.draftedBy)
        assertEquals("en", d.language)
        assertFalse(d.confirmedByUser)
        assertTrue(d.text, d.text.startsWith("Draft summary"))
        assertTrue(d.text.contains("not an engineer's survey"))
        assertTrue(d.text, d.text.contains("Tower B, 1204: 4 finding(s) in 2 of 3 room(s)."))
        assertTrue(d.text, d.text.contains("• Kitchen: crack 1, damp patch 2"))
        assertTrue(d.text, d.text.contains("• Bedroom 1: hollow tile 1"))
        assertFalse(d.text.contains("Bathroom 1:"))
        assertTrue(d.text.contains("1 finding(s) marked high severity"))
        assertTrue(d.text.contains("2 finding(s) have no severity set yet"))
        assertTrue(d.text.contains("automatic screening results"))
        // Next steps only for the types found.
        assertTrue(d.text.contains("Damp patches:"))
        assertTrue(d.text.contains("Hollow tiles:"))
        assertTrue(d.text.contains("Cracks:"))
        assertFalse(d.text.contains("Uneven surfaces:"))
    }

    @Test fun hindiTemplate() {
        val d = TemplateSummaryDrafter.draft(input, "hi")
        assertEquals("hi", d.language)
        assertTrue(d.text, d.text.startsWith("सारांश का मसौदा"))
        assertTrue(d.text, d.text.contains("• Kitchen: दरार 1, सीलन जैसा धब्बा 2"))
        assertTrue(d.text.contains("संभावित अगले कदम"))
        assertTrue(d.text.contains("खोखली टाइलें"))
    }

    @Test fun noFindingsSaysWhatThatDoesNotMean() {
        val d = TemplateSummaryDrafter.draft(input.copy(findings = emptyList()), "en")
        assertTrue(d.text.contains("does not mean the flat has no defects"))
    }

    @Test fun noVisionOrTapMeansNoAutomaticDisclaimer() {
        val d = TemplateSummaryDrafter.draft(input.copy(findings = input.findings.filter { it.source == FindingSource.VOICE }), "en")
        assertFalse(d.text.contains("automatic screening"))
    }

    @Test fun factsCarryNoNotesAndOnlyStructuredFields() {
        val f = TemplateSummaryDrafter.facts(input)
        assertTrue(f, f.contains("- Kitchen: damp patch x2, severity high x1, on wall"))
        assertTrue(f.contains("- Bedroom 1: hollow tile x1"))
        assertTrue(f.contains("Findings: 4"))
    }

    @Test fun llmDraftIsLabelledAndGrounded() = runTest {
        val llm = FakeLlm("The kitchen has 2 damp patches and a crack. Bedroom 1 has a hollow tile.\nNext steps: fix the water source.")
        val r = LlmSummaryDrafter(llm).draft(input, "en")
        assertNull(r.llmFailure)
        assertEquals("llm", r.draft.draftedBy)
        assertTrue(r.draft.text.startsWith("Draft summary. This is a screening record, not an engineer's survey."))
        assertTrue(r.draft.text.contains("2 damp patches"))
    }

    @Test fun llmDraftWithAnInventedNumberFallsBackToTheTemplate() = runTest {
        val llm = FakeLlm("There are 7 cracks and repairs will cost 50000 rupees.")
        val r = LlmSummaryDrafter(llm).draft(input, "en")
        assertNotNull(r.llmFailure)
        assertEquals("template", r.draft.draftedBy)
    }

    @Test fun devanagariDigitsAreCheckedToo() {
        val facts = TemplateSummaryDrafter.facts(input)
        assertNull(LlmSummaryDrafter.check("रसोई में २ सीलन के धब्बे हैं।", facts))
        assertNotNull(LlmSummaryDrafter.check("रसोई में ९ दरारें हैं।", facts))
    }

    @Test fun numberWordsAreCheckedToo() {
        val facts = TemplateSummaryDrafter.facts(input)
        assertNotNull(LlmSummaryDrafter.check("There are nine cracks in the kitchen walls.", facts))
        assertNotNull(LlmSummaryDrafter.check("रसोई में नौ दरारें हैं, इंजीनियर से जाँच कराएँ।", facts))
        // "a"/"one" is not a count we can check; "do" is an English word, not Hindi "two".
        assertNull(LlmSummaryDrafter.check("One damp patch was seen. Do get it checked by a plumber.", facts))
    }

    @Test fun llmErrorOrEmptyReplyFallsBack() = runTest {
        assertEquals("template", LlmSummaryDrafter(FakeLlm(error = RuntimeException("oom"))).draft(input, "hi").draft.draftedBy)
        assertEquals("template", LlmSummaryDrafter(FakeLlm("<think>hmm</think>")).draft(input, "en").draft.draftedBy)
    }
}
