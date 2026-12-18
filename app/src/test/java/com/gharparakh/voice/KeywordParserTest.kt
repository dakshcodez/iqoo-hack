package com.gharparakh.voice

import com.gharparakh.data.FindingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordParserTest {

    private val parser = KeywordParser()

    /** The default rooms from inspect/NewInspectionScreen, with English names. */
    private val ctx = VoiceContext(
        rooms = listOf(
            RoomRef("LIV", "Living room"),
            RoomRef("KIT", "Kitchen"),
            RoomRef("BR1", "Bedroom 1"),
            RoomRef("BR2", "Bedroom 2"),
            RoomRef("BA1", "Bathroom 1"),
            RoomRef("BAL", "Balcony"),
        ),
        currentRoomCode = "LIV",
    )

    /** The same rooms named in Hindi, as a phone set to Hindi creates them. */
    private val ctxHi = ctx.copy(
        rooms = listOf(
            RoomRef("LIV", "बैठक"), RoomRef("KIT", "रसोई"), RoomRef("BR1", "शयनकक्ष 1"),
            RoomRef("BR2", "शयनकक्ष 2"), RoomRef("BA1", "बाथरूम 1"), RoomRef("BAL", "बालकनी"),
        ),
    )

    private fun parse(s: String, c: VoiceContext = ctx) = parser.parseNow(s, c)

    private fun assertFinding(s: String, type: FindingType, room: String? = null, surface: String? = null, c: VoiceContext = ctx) {
        val r = parse(s, c)
        val i = r.intent
        assertTrue("'$s' gave $r", i is VoiceIntent.AddFinding)
        i as VoiceIntent.AddFinding
        assertEquals("type for '$s'", type, i.type)
        assertEquals("room for '$s'", room, i.roomCode)
        if (surface != null) assertEquals("surface for '$s'", surface, i.surface)
        assertEquals(ParserKind.KEYWORD, r.parser)
    }

    private fun assertIntent(s: String, expected: VoiceIntent, c: VoiceContext = ctx) =
        assertEquals("'$s'", expected, parse(s, c).intent)

    private fun assertNone(s: String, reason: NoIntentReason, c: VoiceContext = ctx) {
        val r = parse(s, c)
        assertNull("'$s' should give no intent, gave ${r.intent}", r.intent)
        assertEquals("'$s'", reason, r.reason)
    }

    // ---- Defects, English ------------------------------------------------------------------------

    @Test fun englishCracks() {
        assertFinding("There is a crack in the wall near the window", FindingType.CRACK, surface = "wall")
        assertFinding("Cracked plaster on the ceiling", FindingType.CRACK, surface = "ceiling")
        assertFinding("hairline cracks above the door", FindingType.CRACK, surface = "door")
    }

    @Test fun englishOtherTypes() {
        assertFinding("This tile sounds hollow", FindingType.HOLLOW_TILE, surface = "tile")
        assertFinding("damp patch on the bathroom ceiling", FindingType.DAMP_PATCH, room = "BA1", surface = "ceiling")
        assertFinding("seepage behind the wardrobe", FindingType.DAMP_PATCH)
        assertFinding("The floor is uneven here", FindingType.UNEVEN_SURFACE, surface = "floor")
        assertFinding("floor is not level", FindingType.UNEVEN_SURFACE)
        assertFinding("Paint is peeling off", FindingType.FINISH_DEFECT)
        assertFinding("chipped tile in the corner", FindingType.FINISH_DEFECT)
        assertFinding("switch board not working", FindingType.OTHER)
    }

    // ---- Defects, Hinglish -----------------------------------------------------------------------

    @Test fun hinglish() {
        assertFinding("deewar mein daraar hai", FindingType.CRACK, surface = "wall")
        assertFinding("diwar me darar", FindingType.CRACK, surface = "wall")
        assertFinding("yahan seelan hai", FindingType.DAMP_PATCH)
        assertFinding("chhat se paani tapak raha hai", FindingType.DAMP_PATCH, surface = "ceiling")
        assertFinding("tile khokhli hai", FindingType.HOLLOW_TILE, surface = "tile")
        assertFinding("ye tile khokla lag raha", FindingType.HOLLOW_TILE)
        assertFinding("farsh ooncha neecha hai", FindingType.UNEVEN_SURFACE, surface = "floor")
        assertFinding("darwaza tedha hai", FindingType.UNEVEN_SURFACE, surface = "door")
        assertFinding("paint ukhad raha hai", FindingType.FINISH_DEFECT)
        assertFinding("switch kharab hai", FindingType.OTHER)
    }

    @Test fun plumbingLeakIsOtherButCeilingLeakIsDamp() {
        assertFinding("nal tapak raha hai", FindingType.OTHER)
        assertFinding("the tap is leaking", FindingType.OTHER)
        assertFinding("water leaking from the ceiling", FindingType.DAMP_PATCH)
        assertFinding("pipe ke paas seelan hai", FindingType.DAMP_PATCH) // seelan is damp whatever the fixture
    }

    // ---- Defects, Devanagari ---------------------------------------------------------------------

    @Test fun devanagari() {
        assertFinding("दीवार में दरार है", FindingType.CRACK, surface = "wall")
        assertFinding("यहाँ सीलन है", FindingType.DAMP_PATCH)
        assertFinding("टाइल खोखली है", FindingType.HOLLOW_TILE, surface = "tile")
        assertFinding("नल टपक रहा है", FindingType.OTHER)
        assertFinding("फर्श ऊँचा नीचा है", FindingType.UNEVEN_SURFACE, surface = "floor")
        assertFinding("पेंट उखड़ रहा है", FindingType.FINISH_DEFECT)
        assertFinding("दरवाज़ा टेढ़ा है", FindingType.UNEVEN_SURFACE, surface = "door")
    }

    @Test fun nuktaAndChandrabinduVariantsMatch() {
        assertFinding("पेंट उखड रहा है", FindingType.FINISH_DEFECT) // without nukta
        assertFinding("फर्श ऊंचा नीचा है", FindingType.UNEVEN_SURFACE) // anusvara instead of chandrabindu
    }

    // ---- Priority, also-heard, negation -----------------------------------------------------------

    @Test fun moreSpecificTypeWinsAndOthersAreReported() {
        val r = parse("paint peeling because of seelan")
        assertEquals(FindingType.DAMP_PATCH, (r.intent as VoiceIntent.AddFinding).type)
        assertEquals(listOf(FindingType.FINISH_DEFECT), r.alsoHeard)
        assertFinding("crack in the paint", FindingType.CRACK)
    }

    @Test fun negatedDefectsAreNotRecorded() {
        assertNone("no cracks in this wall", NoIntentReason.NEGATED)
        assertNone("koi daraar nahi hai", NoIntentReason.NEGATED)
        assertNone("यहाँ सीलन नहीं है", NoIntentReason.NEGATED)
        assertNone("bina crack ke", NoIntentReason.NEGATED)
    }

    @Test fun phrasesThatCarryTheirOwnNegationStillCount() {
        assertFinding("floor level nahi hai", FindingType.UNEVEN_SURFACE)
        assertFinding("दीवार सीधी नहीं है", FindingType.UNEVEN_SURFACE, surface = "wall")
        assertFinding("deewar barabar nahi hai", FindingType.UNEVEN_SURFACE, surface = "wall")
    }

    @Test fun noteIsTheTranscript() {
        val i = parse("  Crack near the window  ").intent as VoiceIntent.AddFinding
        assertEquals("Crack near the window", i.note)
    }

    // ---- Rooms -----------------------------------------------------------------------------------

    @Test fun findingWithRoom() {
        assertFinding("kitchen mein seelan hai", FindingType.DAMP_PATCH, room = "KIT")
        assertFinding("rasoi ki deewar mein daraar", FindingType.CRACK, room = "KIT")
        assertFinding("bedroom 2 mein tile khokhli hai", FindingType.HOLLOW_TILE, room = "BR2")
        assertFinding("doosre bedroom mein crack", FindingType.CRACK, room = "BR2")
        assertFinding("crack in bedroom two", FindingType.CRACK, room = "BR2")
        assertFinding("बाथरूम में सीलन है", FindingType.DAMP_PATCH, room = "BA1")
        assertFinding("balcony floor is sloping", FindingType.UNEVEN_SURFACE, room = "BAL")
        assertFinding("hall mein paint ukhda hua", FindingType.FINISH_DEFECT, room = "LIV")
    }

    @Test fun balconyIsNotABathroom() {
        assertIntent("go to the balcony", VoiceIntent.SetRoom("BAL"))
        assertIntent("go to the bathroom", VoiceIntent.SetRoom("BA1"))
    }

    @Test fun setRoom() {
        assertIntent("kitchen", VoiceIntent.SetRoom("KIT"))
        assertIntent("ab kitchen mein chalo", VoiceIntent.SetRoom("KIT"))
        assertIntent("now in bedroom 1", VoiceIntent.SetRoom("BR1"))
        assertIntent("pehla bedroom", VoiceIntent.SetRoom("BR1"))
        assertIntent("रसोई में चलो", VoiceIntent.SetRoom("KIT"))
        assertIntent("शयनकक्ष 2", VoiceIntent.SetRoom("BR2"), ctxHi)
        assertIntent("BR2", VoiceIntent.SetRoom("BR2"))
        assertIntent("br 2", VoiceIntent.SetRoom("BR2"))
    }

    @Test fun ambiguousRoomAsksInsteadOfGuessing() {
        val r = parse("go to the bedroom")
        assertNull(r.intent)
        assertEquals(NoIntentReason.AMBIGUOUS_ROOM, r.reason)
        assertEquals(listOf("BR1", "BR2"), r.roomCandidates)
        assertNone("bedroom mein crack hai", NoIntentReason.AMBIGUOUS_ROOM)
    }

    @Test fun ambiguousRoomResolvesToTheCurrentOne() {
        assertFinding("bedroom mein crack hai", FindingType.CRACK, room = "BR2", c = ctx.copy(currentRoomCode = "BR2"))
    }

    @Test fun roomThatIsNotInThisInspection() {
        assertNone("bedroom 3 mein crack", NoIntentReason.UNKNOWN_ROOM)
        val noBalcony = ctx.copy(rooms = ctx.rooms.filterNot { it.code == "BAL" })
        assertNone("go to the balcony", NoIntentReason.UNKNOWN_ROOM, noBalcony)
    }

    @Test fun customRoomNameFromSetup() {
        val c = ctx.copy(rooms = ctx.rooms + RoomRef("PUJ", "Pooja room"))
        assertIntent("pooja room", VoiceIntent.SetRoom("PUJ"), c)
        assertFinding("pooja room mein seelan", FindingType.DAMP_PATCH, room = "PUJ", c = c)
    }

    @Test fun numberWordNextToAnUnnumberedRoomIsIgnored() {
        assertFinding("kitchen ek crack hai", FindingType.CRACK, room = "KIT")
    }

    // ---- Commands --------------------------------------------------------------------------------

    @Test fun commands() {
        assertIntent("take a photo", VoiceIntent.CapturePhoto)
        assertIntent("photo lo", VoiceIntent.CapturePhoto)
        assertIntent("tasveer khincho", VoiceIntent.CapturePhoto)
        assertIntent("फोटो लो", VoiceIntent.CapturePhoto)
        assertIntent("start tap mode", VoiceIntent.StartTapMode)
        assertIntent("tap test karo", VoiceIntent.StartTapMode)
        assertIntent("thok ke dekho", VoiceIntent.StartTapMode)
        assertIntent("टैप मोड शुरू करो", VoiceIntent.StartTapMode)
        assertIntent("finish inspection", VoiceIntent.FinishInspection)
        assertIntent("inspection khatam karo", VoiceIntent.FinishInspection)
        assertIntent("जांच खत्म करो", VoiceIntent.FinishInspection)
        assertIntent("जाँच ख़त्म", VoiceIntent.FinishInspection)
        assertIntent("read the summary", VoiceIntent.ReadSummary)
        assertIntent("summary sunao", VoiceIntent.ReadSummary)
        assertIntent("सारांश सुनाओ", VoiceIntent.ReadSummary)
    }

    @Test fun commandBeatsDefect() {
        assertIntent("crack ki photo lo", VoiceIntent.CapturePhoto)
    }

    @Test fun waterTapIsNotTapMode() {
        assertFinding("tap leaking in the kitchen", FindingType.OTHER, room = "KIT")
    }

    // ---- Nothing ---------------------------------------------------------------------------------

    @Test fun emptyAndUnknown() {
        assertNone("", NoIntentReason.EMPTY)
        assertNone("   ...  ", NoIntentReason.EMPTY)
        assertNone("hello how are you", NoIntentReason.NOT_UNDERSTOOD)
        assertNone("नमस्ते", NoIntentReason.NOT_UNDERSTOOD)
    }

    @Test fun fixtureFailuresAreFindingsNotRoomChanges() {
        val ctx = VoiceContext(
            rooms = listOf(RoomRef("LIV", "Living room"), RoomRef("KIT", "Kitchen"), RoomRef("BAL", "Balcony")),
            currentRoomCode = "LIV",
        )
        val k = KeywordParser()
        // Both were misread before: a room switch, and "not understood".
        val railing = k.parseNow("balcony railing is loose", ctx).intent as VoiceIntent.AddFinding
        assertEquals(FindingType.OTHER, railing.type)
        assertEquals("BAL", railing.roomCode)
        val door = k.parseNow("the door does not close properly", ctx).intent as VoiceIntent.AddFinding
        assertEquals(FindingType.OTHER, door.type)
        assertEquals("door", door.surface)
        assertEquals(FindingType.OTHER, (k.parseNow("kitchen ki khidki khulti nahi", ctx).intent as VoiceIntent.AddFinding).type)
        // A loose tile is still a hollow tile: the specific type wins.
        assertEquals(FindingType.HOLLOW_TILE, (k.parseNow("tile is loose in the kitchen", ctx).intent as VoiceIntent.AddFinding).type)
    }

    @Test fun kamraAloneMeansTheCurrentRoom() {
        assertFinding("is kamre mein seelan hai", FindingType.DAMP_PATCH, room = null)
        assertFinding("इस कमरे में सीलन है", FindingType.DAMP_PATCH, room = null)
    }

    @Test fun aNumberedKamraIsABedroom() {
        assertIntent("doosre kamre mein chalo", VoiceIntent.SetRoom("BR2"))
    }

    @Test fun theRoomAfterSeIsTheTarget() {
        assertIntent("kitchen se bedroom 2 mein chalo", VoiceIntent.SetRoom("BR2"))
    }

    @Test fun wordsInsideLongerWordsDoNotCount() {
        assertFinding("stainless steel sink is leaking", FindingType.OTHER) // not a stain
        assertFinding("the cornice moulding is chipped", FindingType.FINISH_DEFECT) // not mould
        assertFinding("bathroom mein paani jama hai", FindingType.UNEVEN_SURFACE, room = "BA1") // jama is not jam
    }

    @Test fun phrasesWithTheirOwnNegationAreDefects() {
        assertFinding("no earthing in this socket", FindingType.OTHER)
        assertFinding("no slope in the balcony", FindingType.UNEVEN_SURFACE, room = "BAL")
        assertNone("no water stains here", NoIntentReason.NEGATED)
        assertNone("the tap is not leaking", NoIntentReason.NEGATED)
    }

    @Test fun contextDecidesTheTypeOfStainsAndDamage() {
        assertFinding("stain on the ceiling", FindingType.DAMP_PATCH, surface = "ceiling")
        assertFinding("stain on the wall", FindingType.FINISH_DEFECT, surface = "wall")
        assertFinding("broken tile", FindingType.FINISH_DEFECT, surface = "tile")
        assertFinding("broken door handle", FindingType.OTHER, surface = "door")
    }

    @Test fun switchingRoomIsNotASwitchFault() {
        assertIntent("switch to the kitchen", VoiceIntent.SetRoom("KIT"))
        assertFinding("kitchen ka switch kharab hai", FindingType.OTHER, room = "KIT")
    }

    @Test fun splitAcIsNotACrack() {
        assertTrue(parse("split AC not cooling").intent !is VoiceIntent.AddFinding || (parse("split AC not cooling").intent as VoiceIntent.AddFinding).type != FindingType.CRACK)
        assertFinding("split in the wall", FindingType.CRACK)
    }

    @Test fun undoNeverAddsAFinding() {
        assertNone("galti ho gayi crack wala hata do", NoIntentReason.UNDO)
        assertNone("delete the last finding", NoIntentReason.UNDO)
        assertNone("पिछला वाला हटाओ", NoIntentReason.UNDO)
    }

    @Test fun knockingIsAFindingWhenADefectIsNamed() {
        assertFinding("tile thokne pe khali awaz aati hai", FindingType.HOLLOW_TILE, surface = "tile")
        assertIntent("kitchen ki tile thok ke dekho", VoiceIntent.StartTapMode)
        assertIntent("let me tap the tiles", VoiceIntent.StartTapMode)
    }

    @Test fun commandsWithWordsInBetween() {
        assertIntent("inspection ko khatam kar do", VoiceIntent.FinishInspection)
        assertIntent("complete the inspection please", VoiceIntent.FinishInspection)
        assertIntent("how many defects did we find", VoiceIntent.ReadSummary)
        assertIntent("कितनी समस्याएं मिलीं", VoiceIntent.ReadSummary)
    }

    @Test fun aRoomBeingLeftIsNotTheTarget() {
        assertIntent("kitchen is done, let's go to the bathroom", VoiceIntent.SetRoom("BA1"))
        assertIntent("balcony ho gayi ab bedroom 1", VoiceIntent.SetRoom("BR1"))
        assertIntent("kitchen ho gaya", VoiceIntent.SetRoom("KIT"))
    }

    @Test fun moreRoomNamesAndNumbers() {
        assertIntent("ek number bedroom mein chalo", VoiceIntent.SetRoom("BR1"))
        assertFinding("crack in the passage wall", FindingType.CRACK, room = "LIV", surface = "wall")
        assertFinding("utility balcony mein seelan", FindingType.DAMP_PATCH, room = "BAL")
        assertNone("the kids room wall has a crack", NoIntentReason.AMBIGUOUS_ROOM)
        assertNone("damp in the puja room", NoIntentReason.UNKNOWN_ROOM)
        assertNone("तीन नंबर बेडरूम में चलो", NoIntentReason.UNKNOWN_ROOM)
    }

    @Test fun aRoomTheUserCreatedStillMatchesByName() {
        val withPooja = ctx.copy(rooms = ctx.rooms + RoomRef("PUJ1", "Pooja room"))
        assertFinding("damp in the pooja room", FindingType.DAMP_PATCH, room = "PUJ1", c = withPooja)
    }

    @Test fun speechSlipsAndNegationReach() {
        assertFinding("hollo tiles near the door", FindingType.HOLLOW_TILE, surface = "tile")
        assertFinding("dump wall in the kitchen", FindingType.DAMP_PATCH, room = "KIT", surface = "wall")
        assertNone("I don't see any crack here", NoIntentReason.NEGATED)
        assertFinding("no no there's a crack here", FindingType.CRACK)
        assertFinding("pankha nahi chal raha", FindingType.OTHER)
    }

    @Test fun aGenericWordAddsNothingNextToASpecificDefect() {
        val r = parse("the tiles are hollow and the grout is missing")
        assertEquals(setOf(FindingType.HOLLOW_TILE, FindingType.FINISH_DEFECT), (listOf((r.intent as VoiceIntent.AddFinding).type) + r.alsoHeard).toSet())
    }

    // ---- Fixes from the review of the forgiving parser (2026-12-18). Fresh sentences, in none of the eval sets. ----

    @Test fun aNegationFarBackNeedsAnyOrASeeingWord() {
        assertFinding("no, it's a crack", FindingType.CRACK)
        assertFinding("don't miss this crack near the switch", FindingType.CRACK)
        assertFinding("never seen a crack this big", FindingType.CRACK)
        assertNone("I did not find any crack here", NoIntentReason.NEGATED)
        assertNone("didn't notice a crack on this side", NoIntentReason.NEGATED)
        assertNone("there isn't a crack, just a shadow", NoIntentReason.NEGATED)
        assertNone("no i don't see any seepage", NoIntentReason.NEGATED)
    }

    @Test fun tooMeansAlsoInAFindingAndTwoOnlyInARoomChange() {
        val inBr1 = ctx.copy(currentRoomCode = "BR1")
        assertFinding("crack in the bedroom too", FindingType.CRACK, room = "BR1", c = inBr1)
        assertFinding("seepage in the bathroom too", FindingType.DAMP_PATCH, room = "BA1")
        assertNone("hairline crack in the bedroom too", NoIntentReason.AMBIGUOUS_ROOM)
        assertIntent("bedroom too", VoiceIntent.SetRoom("BR2"))
        assertFinding("bedroom too mein paint chhil raha hai", FindingType.FINISH_DEFECT, room = "BR2")
    }

    @Test fun furnitureNamedLikeARoomIsNotARoom() {
        assertFinding("crack near the study table", FindingType.CRACK, room = null)
        assertFinding("mandir ke upar seelan", FindingType.DAMP_PATCH, room = null)
        assertNone("damp in the store room", NoIntentReason.UNKNOWN_ROOM)
    }

    @Test fun nearSpellingsThatAreOtherWords() {
        assertFinding("chatkani toot gayi", FindingType.OTHER)
        assertFinding("MCB ka dabba toota hai", FindingType.OTHER)
    }

    @Test fun aDeniedOrRoomFinishIsNotTheEndOfTheInspection() {
        assertTrue(parse("inspection abhi poori nahi hui").intent != VoiceIntent.FinishInspection)
        assertTrue(parse("don't end the inspection yet").intent != VoiceIntent.FinishInspection)
        assertIntent("kitchen inspection done, now balcony", VoiceIntent.SetRoom("BAL"))
        assertIntent("we can finish the inspection now", VoiceIntent.FinishInspection)
    }

    @Test fun aRoomIsOnlyLeftWhenDoneFollowsIt() {
        val inBr1 = ctx.copy(currentRoomCode = "BR1")
        assertFinding("crack in the bedroom wall over the bathroom door", FindingType.CRACK, room = "BR1", c = inBr1)
        assertFinding("bedroom 2 mein crack ho gaya hai bathroom ke darwaze ke paas", FindingType.CRACK, room = "BR2")
        assertIntent("bedroom 1 ka kaam ho gaya ab kitchen", VoiceIntent.SetRoom("KIT"))
    }

    @Test fun aFittingIsAFaultOnlyWithANegationNextToIt() {
        assertNone("the fan is fine, no noise", NoIntentReason.NOT_UNDERSTOOD)
        assertNone("geyser theek hai koi awaaz nahi", NoIntentReason.NOT_UNDERSTOOD)
        assertFinding("exhaust fan not running in the kitchen", FindingType.OTHER, room = "KIT")
    }
}
