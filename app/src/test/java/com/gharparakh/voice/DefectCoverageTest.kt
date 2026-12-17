package com.gharparakh.voice

import com.gharparakh.data.FindingType
import com.gharparakh.data.FindingType.CRACK
import com.gharparakh.data.FindingType.DAMP_PATCH
import com.gharparakh.data.FindingType.FINISH_DEFECT
import com.gharparakh.data.FindingType.HOLLOW_TILE
import com.gharparakh.data.FindingType.OTHER
import com.gharparakh.data.FindingType.UNEVEN_SURFACE
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coverage of common defects in a new Indian flat, as an inspector would say them in English,
 * Hinglish or Hindi (Devanagari). The utterances were written by us, not recorded from users, so
 * the pass count measures glossary coverage, not accuracy on real speech.
 *
 * Mapping onto the fixed FindingType set (data/ is a shared contract):
 * - plumbing faults (leaking tap, low pressure, blocked drain), electrical faults, fittings that
 *   do not work or are broken (handles, locks, railings, sinks) -> OTHER, the words kept in the note;
 * - water pooling on a floor and a wrong balcony slope -> UNEVEN_SURFACE (it is a slope fault);
 * - lippage -> UNEVEN_SURFACE; grout gaps and gaps round frames -> FINISH_DEFECT;
 * - seepage, efflorescence and stains on a ceiling -> DAMP_PATCH;
 * - cracked or broken glass -> CRACK on the window.
 */
class DefectCoverageTest {

    private val parser = KeywordParser()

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

    private sealed interface Expect
    private data class Finding(val type: FindingType, val room: String? = null, val surface: String? = null) : Expect
    private data class Intent(val intent: VoiceIntent) : Expect
    private data class NoIntent(val reason: NoIntentReason) : Expect

    private infix fun String.gives(e: Expect) = this to e
    private fun f(type: FindingType, room: String? = null, surface: String? = null) = Finding(type, room, surface)

    private val cases: List<Pair<String, Expect>> = listOf(
        // ---- Plumbing ----
        "the kitchen tap is leaking" gives f(OTHER, "KIT"),
        "bathroom ka nal tapak raha hai" gives f(OTHER, "BA1"),
        "नल से पानी टपक रहा है" gives f(OTHER),
        "no water pressure in the bathroom shower" gives f(OTHER, "BA1"),
        "low pressure in the kitchen tap" gives f(OTHER, "KIT"),
        "paani ka pressure bahut kam hai" gives f(OTHER),
        "पानी का प्रेशर कम है" gives f(OTHER),
        "kitchen mein paani nahi aa raha" gives f(OTHER, "KIT"),
        "the drain in the bathroom is blocked" gives f(OTHER, "BA1"),
        "kitchen sink ki naali jam hai" gives f(OTHER, "KIT"),
        "नाली बंद है" gives f(OTHER),
        "water not draining from the shower area" gives f(OTHER),
        "washbasin ka paani nahi nikal raha" gives f(OTHER),
        "flush is not working" gives f(OTHER),
        "geyser se leak ho raha hai" gives f(OTHER),
        "commode hil raha hai" gives f(OTHER),
        "pipe joint leaking under the wash basin" gives f(OTHER),
        "stainless steel sink is leaking" gives f(OTHER),
        "water is pooling on the bathroom floor" gives f(UNEVEN_SURFACE, "BA1", "floor"),
        "bathroom mein paani jama ho jata hai" gives f(UNEVEN_SURFACE, "BA1"),
        "बाथरूम के फर्श पर पानी जमा होता है" gives f(UNEVEN_SURFACE, "BA1", "floor"),
        "standing water near the shower" gives f(UNEVEN_SURFACE),

        // ---- Electrical ----
        "switch not working in bedroom 1" gives f(OTHER, "BR1"),
        "hall ka switch kaam nahi kar raha" gives f(OTHER, "LIV"),
        "स्विच काम नहीं कर रहा" gives f(OTHER),
        "socket is loose" gives f(OTHER),
        "kitchen ka socket dheela hai" gives f(OTHER, "KIT"),
        "सॉकेट ढीला है" gives f(OTHER),
        "there is no earthing in the kitchen socket" gives f(OTHER, "KIT"),
        "earthing nahi hai" gives f(OTHER),
        "अर्थिंग नहीं है" gives f(OTHER),
        "MCB keeps tripping" gives f(OTHER),
        "mcb baar baar trip ho raha hai" gives f(OTHER),
        "एमसीबी ट्रिप हो रहा है" gives f(OTHER),
        "sparking from the switch board" gives f(OTHER),
        "bedroom 2 ki light nahi jal rahi" gives f(OTHER, "BR2"),
        "bijli nahi aa rahi kitchen mein" gives f(OTHER, "KIT"),
        "fan is wobbling" gives f(OTHER),

        // ---- Doors and windows ----
        "the bedroom 1 door won't close" gives f(OTHER, "BR1", "door"),
        "darwaza band nahi hota" gives f(OTHER, surface = "door"),
        "दरवाजा बंद नहीं होता" gives f(OTHER, surface = "door"),
        "balcony door is jammed" gives f(OTHER, "BAL", "door"),
        "the window does not lock" gives f(OTHER, surface = "window"),
        "kitchen ki khidki khulti nahi" gives f(OTHER, "KIT", "window"),
        "gap between the door and the frame" gives f(FINISH_DEFECT, surface = "door"),
        "khidki mein gap hai, hawa aati hai" gives f(FINISH_DEFECT, surface = "window"),
        "the door handle is broken" gives f(OTHER, surface = "door"),
        "darwaze ka handle toota hua hai" gives f(OTHER, surface = "door"),
        "खिड़की का हैंडल टूटा है" gives f(OTHER, surface = "window"),
        "window glass is cracked" gives f(CRACK, surface = "window"),
        "khidki ka kaanch toota hai" gives f(CRACK, surface = "window"),
        "खिड़की का शीशा टूटा हुआ है" gives f(CRACK, surface = "window"),
        "dusre bedroom ki khidki ka kaanch toota hai" gives f(CRACK, "BR2", "window"),

        // ---- Tiles ----
        "this floor tile sounds hollow" gives f(HOLLOW_TILE, surface = "floor"),
        "bedroom 2 ki tile khokhli hai" gives f(HOLLOW_TILE, "BR2", "tile"),
        "टाइल खोखली लग रही है" gives f(HOLLOW_TILE, surface = "tile"),
        "cracked tile near the kitchen sink" gives f(CRACK, "KIT", "tile"),
        "tile mein darar hai" gives f(CRACK, surface = "tile"),
        "टाइल में दरार है" gives f(CRACK, surface = "tile"),
        "lippage between the floor tiles in the hall" gives f(UNEVEN_SURFACE, "LIV", "floor"),
        "tiles upar neeche hain" gives f(UNEVEN_SURFACE, surface = "tile"),
        "टाइलें ऊपर नीचे हैं" gives f(UNEVEN_SURFACE, surface = "tile"),
        "grout is missing between the tiles" gives f(FINISH_DEFECT, surface = "tile"),
        "tile ke joints khule hain" gives f(FINISH_DEFECT, surface = "tile"),
        "bathroom tiles have gaps in the grout" gives f(FINISH_DEFECT, "BA1", "tile"),

        // ---- Walls ----
        "paint is peeling on the living room wall" gives f(FINISH_DEFECT, "LIV", "wall"),
        "deewar ka paint ukhad raha hai" gives f(FINISH_DEFECT, surface = "wall"),
        "दीवार का पेंट उखड़ रहा है" gives f(FINISH_DEFECT, surface = "wall"),
        "seepage on the bedroom 2 wall" gives f(DAMP_PATCH, "BR2", "wall"),
        "deewar mein seelan aa rahi hai" gives f(DAMP_PATCH, surface = "wall"),
        "दीवार में सीलन है" gives f(DAMP_PATCH, surface = "wall"),
        "white salt deposits on the wall, looks like efflorescence" gives f(DAMP_PATCH, surface = "wall"),
        "deewar par safed parat jam gayi hai" gives f(DAMP_PATCH, surface = "wall"),
        "seelan ki wajah se paint ukhad raha hai" gives f(DAMP_PATCH),
        "crack in the wall above the window" gives f(CRACK, surface = "wall"),
        "diwar mein badi darar hai" gives f(CRACK, surface = "wall"),
        "hall ki deewar par hairline crack hai" gives f(CRACK, "LIV", "wall"),
        "रसोई की दीवार में दरार है" gives f(CRACK, "KIT", "wall"),

        // ---- Ceiling ----
        "there is a yellow stain on the ceiling" gives f(DAMP_PATCH, surface = "ceiling"),
        "chhat pe daag hai" gives f(DAMP_PATCH, surface = "ceiling"),
        "छत पर पानी का दाग है" gives f(DAMP_PATCH, surface = "ceiling"),
        "bathroom ceiling has brown stains" gives f(DAMP_PATCH, "BA1", "ceiling"),

        // ---- Railing ----
        "the balcony railing is loose" gives f(OTHER, "BAL", "railing"),
        "railing hil rahi hai" gives f(OTHER, surface = "railing"),
        "बालकनी की रेलिंग हिल रही है" gives f(OTHER, "BAL", "railing"),
        "railing ka welding toota hai" gives f(OTHER, surface = "railing"),

        // ---- Kitchen platform and sink ----
        "crack in the kitchen platform" gives f(CRACK, "KIT", "platform"),
        "platform ka granite chip ho gaya hai" gives f(FINISH_DEFECT, surface = "platform"),
        "kitchen sink is leaking under the platform" gives f(OTHER, "KIT", "platform"),
        "किचन के प्लेटफार्म में दरार है" gives f(CRACK, "KIT", "platform"),
        "sink is loose" gives f(OTHER),
        "platform ki slope sink ki taraf nahi hai" gives f(UNEVEN_SURFACE, surface = "platform"),

        // ---- Balcony slope ----
        "balcony slope is wrong, water flows inside" gives f(UNEVEN_SURFACE, "BAL"),
        "balcony mein slope nahi hai" gives f(UNEVEN_SURFACE, "BAL"),
        "बालकनी का ढलान गलत है" gives f(UNEVEN_SURFACE, "BAL"),
        "there is no slope on the balcony floor" gives f(UNEVEN_SURFACE, "BAL", "floor"),

        // ---- Negation ----
        "no crack here" gives NoIntent(NoIntentReason.NEGATED),
        "no cracks in the kitchen" gives NoIntent(NoIntentReason.NEGATED),
        "yahan koi seelan nahi hai" gives NoIntent(NoIntentReason.NEGATED),
        "दीवार में कोई दरार नहीं है" gives NoIntent(NoIntentReason.NEGATED),
        "the wall is not cracked" gives NoIntent(NoIntentReason.NEGATED),
        "tile khokhli nahi hai" gives NoIntent(NoIntentReason.NEGATED),
        "no cracks, but the paint is peeling" gives f(FINISH_DEFECT),

        // ---- Room changes and commands, with defect-like words around ----
        "switch to the kitchen" gives Intent(VoiceIntent.SetRoom("KIT")),
        "go to bedroom 2" gives Intent(VoiceIntent.SetRoom("BR2")),
        "ab bathroom mein chalo" gives Intent(VoiceIntent.SetRoom("BA1")),
        "बालकनी में चलो" gives Intent(VoiceIntent.SetRoom("BAL")),
        "photo of the bathroom leak" gives Intent(VoiceIntent.CapturePhoto),
        "kitchen ki tile thok ke dekho" gives Intent(VoiceIntent.StartTapMode),
        "inspection khatam" gives Intent(VoiceIntent.FinishInspection),
    )

    private fun check(utterance: String, expect: Expect): String? {
        val r = parser.parseNow(utterance, ctx)
        val ok = when (expect) {
            is Finding -> (r.intent as? VoiceIntent.AddFinding)?.let {
                it.type == expect.type && it.roomCode == expect.room && it.surface == expect.surface
            } == true
            is Intent -> r.intent == expect.intent
            is NoIntent -> r.intent == null && r.reason == expect.reason
        }
        return if (ok) null else "'$utterance': expected $expect, got ${r.intent ?: r.reason} (also heard ${r.alsoHeard})"
    }

    @Test fun everyCommonDefectIsUnderstood() {
        val failures = cases.mapNotNull { (u, e) -> check(u, e) }
        val passed = cases.size - failures.size
        println("DefectCoverageTest: $passed / ${cases.size} utterances pass")
        failures.forEach { println("  FAIL $it") }
        assertTrue("$passed / ${cases.size} pass:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theSetIsLargeAndMixesLanguages() {
        assertTrue(cases.size >= 80)
        val devanagari = cases.count { (u, _) -> u.any { it in '\u0900'..'\u097F' } }
        assertTrue("Devanagari cases: $devanagari", devanagari >= 15)
        assertTrue(cases.map { it.first }.toSet().size == cases.size)
    }
}
