package com.gharparakh.voice

import com.gharparakh.data.FindingType

/**
 * Words the keyword parser listens for, in English, Hindi (Devanagari) and Hinglish (romanised
 * Hindi as speech engines and people type it). Spellings are normalised by [TextMatch.normalise],
 * so a nukta or chandrabindu variant does not need its own entry. A trailing `*` matches any ending.
 *
 * Written from how we and our families describe flat defects, not copied from any app.
 */
object Glossary {

    // ---- Commands -------------------------------------------------------------------------------

    val finishInspection = listOf(
        "finish inspection", "end inspection", "complete inspection", "stop inspection",
        "inspection complete", "inspection done", "inspection finished", "inspection over",
        "inspection khatam", "inspection khatm", "inspection khatam karo", "inspection poora", "inspection pura",
        "inspection band karo", "jaanch khatam", "janch khatam", "jaanch poori", "jaanch puri", "janch puri",
        "निरीक्षण समाप्त", "निरीक्षण पूरा", "निरीक्षण खत्म", "जांच खत्म", "जांच पूरी", "जांच समाप्त",
        "इंस्पेक्शन खत्म", "इंस्पेक्शन पूरा",
        // With a word or two between: "end the inspection", "inspection ko khatam kar do".
        "finish .. inspection", "end .. inspection", "complete .. inspection", "stop .. inspection", "close .. inspection",
        "inspection .. khatam", "inspection .. khatm", "inspection .. band", "inspection .. poor*", "inspection .. pur*",
        "inspection .. complete", "inspection .. done", "inspection .. finish*",
        "jaanch .. khatam", "janch .. khatam", "jaanch .. poor*", "janch .. pur*",
        "निरीक्षण .. खत्म", "निरीक्षण .. पूरा", "निरीक्षण .. समाप्त", "जांच .. खत्म", "जांच .. पूरी", "जांच .. पूरा",
        "इंस्पेक्शन .. खत्म", "इंस्पेक्शन .. पूरा",
    )

    val readSummary = listOf(
        "summar*", "read summary", "read the summary", "read report", "what did we find", "what have we found",
        "saransh", "saaransh", "summary sunao", "summary batao", "report sunao", "report padho",
        "kya kya mila", "सारांश", "समरी", "क्या क्या मिला", "रिपोर्ट सुनाओ", "रिपोर्ट पढ़ो",
        // Questions about the count, which name a defect word without reporting one.
        "how many .. found", "how many .. find", "how many .. so far", "how many defects", "how many problems",
        "how many findings", "how many issues", "kitne .. mil*", "kitni .. mil*", "kitne .. ab tak", "kitni .. ab tak",
        "कितने .. मिल*", "कितनी .. मिल*", "कितने .. अब तक", "कितनी .. अब तक",
        "list .. finding*", "list .. defect*", "list .. problem*", "list .. issue*",
    )

    val startTapMode = listOf(
        "tap mode", "tap test", "tap testing", "tapping", "start tap*", "tap karo", "tap shuru", "tap check",
        "knock test", "knocking test", "coin test", "sound test", "thak thak", "thapthap*",
        "टैप मोड", "टैप टेस्ट", "टैप करो", "टैप शुरू", "थपथप*",
    )

    /**
     * Knocking words that only start tap mode when no defect is named: "thok ke dekho" is a
     * command, but "thokne pe khali awaz aati hai" reports a hollow tile.
     */
    val startTapModeWeak = listOf(
        "thok*", "ठोक*", "knock*", "tap .. tile*", "tap .. floor*", "tap .. wall*", "tap .. deewar*", "टैप .. टाइल*",
    )

    /**
     * Asking to take back a finding. There is no voice undo, so these must never add a finding
     * ("galti ho gayi, crack wala hata do" names a crack but does not report one).
     */
    val undo = listOf(
        "undo", "delete*", "cancel .. last", "cancel .. previous", "cancel that", "cancel it",
        "remove .. last", "remove .. previous", "remove that", "remove it", "take back",
        "hata do", "hata de", "hatao", "hata dijiye", "mita do", "mitao", "galti se add*",
        "हटा*", "मिटा*", "डिलीट*", "अनडू",
    )

    val capturePhoto = listOf(
        "photo*", "picture", "pic", "take a pic", "click", "capture", "camera", "snap*", "selfie",
        "tasveer", "tasvir", "photu", "फोटो", "तस्वीर", "कैमरा", "फ़ोटो",
    )

    // ---- Defects --------------------------------------------------------------------------------

    private val crack = listOf(
        "crack*", "crak*", "krack*", "krak*", "fissure*", "fracture*", "hairline", "split", "splits",
        "daraar*", "darar*", "darrar*", "daraad*", "chatak*", "phat gay*", "fat gay*", "phata hua", "fata hua",
        "phati hui", "fati hui",
        // Glass that is cracked or broken is a crack in the pane; the surface says where.
        "broken glass", "glass broken", "glass is broken", "glass toot*", "kaanch toot*", "kanch toot*", "kaach toot*",
        "sheesha toot*", "shisha toot*", "sheesa toot*", "कांच टूट*", "काच टूट*", "शीशा टूट*", "शीशे टूट*",
        "दरार*", "क्रैक*", "क्रेक*", "फटा", "फटी", "फटे", "फट गया", "फट गई", "फट गयी", "चटक*",
    )

    private val hollow = listOf(
        "hollow*", "drummy", "debond*", "loose tile*", "tile loose", "tiles loose", "tile is loose", "tiles are loose",
        "tile hil*", "tile is moving", "tiles are moving", "tile dheeli", "tiles dheeli", "tile dheela",
        "khokhl*", "khokl*", "khokhal*", "khokal*", "dhap dhap", "khali awaz", "khaali awaz", "khali aawaz",
        "khaali aawaz", "khali awaaz", "khaali awaaz", "khokhli awaz",
        "खोखल*", "खोखली", "खोखला", "खोखले", "खाली आवाज", "टाइल हिल*", "ढीली टाइल", "टाइल ढीली",
        "हॉलो", "हालो", "होलो",
    )

    /** Damp words that are damp whatever else is said. */
    private val dampStrong = listOf(
        "damp*", "seepage", "seep*", "moist*", "wet", "fungus", "fungal",
        // Not "mould*": that would catch "moulding", the cornice.
        "mould", "moulds", "mouldy", "mold", "molds", "moldy",
        "water stain*", "water mark*", "water patch*",
        // Efflorescence: salts carried out by water, so a damp finding.
        "efflorescence", "salt patch*", "salt deposit*", "white salt", "white deposit*", "white powder", "white patch*",
        "safed parat", "safed namak", "namak aa*", "shora", "सफेद परत", "शोरा",
        "seelan", "silan", "seelapan", "seelen", "seel aa*", "nami", "namee", "geela", "geeli", "gila", "gili",
        "geele", "paani ka daag", "pani ka daag", "paani ke daag", "pani ke daag",
        "सीलन", "सीलापन", "सील", "नमी", "गीला", "गीली", "गीले", "पानी का दाग", "पानी के दाग",
        // Speech engines write "damp" as "dump" and "seelan" as "seal".
        "dump", "dumpness", "seal aa*", "seal in", "seal ho*",
        "फंगस", "फफूंद*", "डैम्प*", "डेम्प*", "सीपेज",
    )

    /** Leak words: damp in a wall or ceiling, but a plumbing fault when a fixture is named. */
    private val leak = listOf(
        "leak*", "drip*", "tapak*", "tapk*", "chu raha", "choo raha", "chu rahi", "choo rahi",
        "risaav", "risav", "rissaav", "rissav", "riss raha", "ris raha",
        "टपक*", "चू रहा", "चू रही", "रिसाव", "रिस रहा", "लीक*",
    )

    private val plumbingFixture = listOf(
        "nal", "nall", "tap", "taps", "faucet*", "pipe*", "flush*", "basin", "sink", "geyser", "commode",
        "drain*", "nali", "naali", "shower", "valve", "washbasin",
        "नल", "पाइप*", "फ्लश", "नाली", "बेसिन", "सिंक", "गीजर", "शावर", "कमोड",
    )

    /** Hardware and fittings: "broken" next to one of these is a fitting fault, not a finish defect. */
    private val fitting = plumbingFixture + listOf(
        "handle*", "lock", "locks", "latch*", "hinge*", "knob*", "bolt*", "tower bolt*", "stopper*", "door closer",
        "kundi", "kundee", "chitkani", "chatkani", "kabza*", "kabje", "hatha", "taala", "tala laga*",
        "railing*", "reling", "grill*", "welding", "switch*", "socket*", "plug*", "fan", "fans", "light", "lights",
        "mcb", "wire*", "wiring", "holder", "pankha", "pankhe", "exhaust*", "bulb*", "tube light", "tubelight",
        "ac", "chimney", "bell", "doorbell", "inverter",
        "हैंडल", "ताला", "कुंडी", "चिटकनी", "कब्जा", "कब्जे", "रेलिंग", "ग्रिल", "स्विच*", "सॉकेट", "प्लग",
        "पंखा", "पंखे", "लाइट", "वायर*", "तार", "बल्ब", "ट्यूबलाइट", "एसी",
    )

    /**
     * Glass that is broken is a crack in the pane (DECISIONS.md 2026-12-17). A broken tile stays a
     * finish defect, as before: a chipped or broken-off piece, with "cracked tile" for a crack.
     */
    private val brittle = listOf("glass", "pane", "kaanch", "kanch", "kaach", "sheesha", "shisha", "कांच", "शीशा", "शीशे")

    private val wallOrCeiling = listOf("wall*", "deewar*", "diwar*", "दीवार*", "दिवार*")

    /** Generic damage words: a fitting fault when a fitting is named ("handle toota"), else a finish defect. */
    private val broken = listOf(
        "broken", "broke", "toota", "tooti", "toote", "tuta", "tuti", "tute", "toot gay*", "tut gay*",
        "टूटा", "टूटी", "टूटे", "टूट गया", "टूट गई", "टूट गयी",
    )

    /** Stains: on a ceiling they are almost always water from above (damp), elsewhere a finish defect. */
    private val stain = listOf(
        // Whole words, not "stain*", which would catch "stainless steel".
        "stain", "stains", "stained", "staining", "discolour*", "discolor*", "daag", "dag", "dhabba", "dhabbe",
        "दाग", "धब्बा", "धब्बे",
    )

    private val ceilingWords = listOf("ceiling", "roof", "chhat", "chhath", "chhaat", "छत", "सीलिंग")

    private val uneven = listOf(
        "uneven*", "not level", "out of level", "slope*", "sloping", "slant*", "tilt*", "bump*", "undulat*",
        "not flat", "not straight", "lippage", "wavy",
        "ooncha neecha", "uncha neecha", "uncha nicha", "ooncha nicha", "unchi neechi", "unchi nichi",
        "tedha", "tedhi", "tedhe", "terha", "terhi", "terhe", "jhuka", "jhuki", "jhuke",
        "level nahi", "level nahin", "seedha nahi", "sidha nahi", "seedhi nahi", "sidhi nahi", "barabar nahi", "baraabar nahi",
        "sapaat nahi", "sapat nahi",
        "upar neeche", "upar niche", "oopar neeche", "oopar niche", "level difference", "height difference",
        // Slope faults: water that stays on a floor, or a balcony or platform that drains the wrong way.
        "no slope", "slope nahi", "slope nahin", "wrong slope", "reverse slope", "slope galat",
        "dhalan*", "dhalaan*", "ढलान*",
        "pool*", "water collect*", "collects water", "water stagnat*", "stagnant", "standing water", "water stands",
        "water stays", "paani jama", "pani jama", "paani jam jata", "paani ruk*", "pani ruk*", "paani bhar*", "pani bhar*",
        "पानी जमा", "पानी रुक*", "पानी भर*",
        "ऊपर नीचे", "उपर नीचे",
        "ऊंचा नीचा", "उंचा नीचा", "ऊंची नीची", "टेढा", "टेढी", "टेढे", "झुका", "झुकी", "झुके",
        "लेवल नहीं", "सीधा नहीं", "सीधी नहीं", "बराबर नहीं", "सपाट नहीं",
        "isn t flat", "aren t flat", "not very flat", "isn t level", "aren t level", "isn t straight", "aren t straight",
        "level .. nahi", "level .. nahin", "barabar .. nahi", "seedha .. nahi", "सीधा .. नहीं", "लेवल .. नहीं",
        "bulg*", "higher than", "lower than", "sticks out", "protrud*",
        "ubad khabad", "ubadkhabad", "ubar khabar", "उबड खाबड", "ऊबड खाबड",
        "stands there", "just stands", "paani khada", "pani khada",
    )

    private val finish = listOf(
        "paint*", "peel*", "chip*", "scratch*", "flak*", "blister*", "rough", "grout*", "gap*",
        "putty", "finishing", "dent", "dents", "dented", "damaged tile*", "patchy",
        "open joint*", "joints open", "joint open", "joints khule", "joint khule", "joint khula", "khule joint*",
        "ukhad*", "ukhd*", "chhil*", "chil raha", "khurach*", "khurech*", "rang", "pent",
        "उखड*", "छिल*", "खरोंच", "रंग", "पेंट*", "जोड़ खुले", "जोड खुले",
        "come off", "came off", "coming off", "comes off", "detach*",
        "poor finish", "bad finish", "finish .. bad", "finish .. poor", "finish .. kharab",
        "joint* .. open", "joint* .. khule", "जोड .. खुले",
    )

    /**
     * Words that say something is wrong without saying what. They make an Other finding only when
     * nothing more specific is heard: "grout is missing" is a finish defect, not also an Other.
     */
    val otherGeneric = listOf(
        "problem*", "issue*", "defect*", "fault*", "damage*", "kharab", "kharaab", "dikkat",
        "gadbad", "samasya", "missing", "खराब", "दिक्कत", "गडबड", "समस्या*",
    )

    private val other = otherGeneric + listOf(
        "not working", "kaam nahi", "kaam nahin",
        "doesn't work", "does not work", "isn't working", "not functioning", "dead",
        "काम नहीं",
        // Electrical. A switch or socket on its own is not a fault ("switch to the kitchen" changes room).
        "short circuit", "trip*", "spark*", "shock", "current lag*", "current maar*", "earthing nahi", "earthing nahin",
        "no earthing", "without earthing", "earthing missing", "earthing not done", "bijli nahi", "bijli nahin",
        "no power", "no electricity", "power nahi", "light nahi", "nahi jal*", "jal nahi*", "not glowing",
        "exposed wire*", "wire* exposed", "naked wire*", "khuli wire", "khule wire", "wire bahar",
        "अर्थिंग नहीं", "बिजली नहीं", "नहीं जल*", "जल नहीं*", "ट्रिप*", "स्पार्क*", "करंट", "शॉक",
        // Plumbing: no water, low pressure, a blocked drain.
        "no water pressure", "low water pressure", "low pressure", "no pressure", "pressure kam", "pressure bahut kam",
        "pressure low", "pressure is low", "pressure nahi", "weak flow", "प्रेशर कम", "प्रेशर नहीं", "प्रेशर बहुत कम",
        "no water supply", "no water coming", "water not coming", "paani nahi aa*", "pani nahi aa*", "पानी नहीं आ*",
        "block*", "chok*", "clog*", "naali band", "nali band", "drain band", "नाली बंद", "not draining",
        "doesn't drain", "does not drain", "slow drain*", "nahi nikal*", "nikal nahi*", "paani nahi ja*", "नहीं निकल*",
        // Fixtures that do not work: doors, windows, railings, cupboards, fittings.
        "loose", "wobbl*", "shaky", "jam", "jammed", "jamming", "jaam", "stuck", "squeak*", "creak*",
        "not closing", "does not close", "doesn't close", "won't close", "not shutting", "doesn't shut",
        "not opening", "does not open", "doesn't open", "won't open", "not locking", "lock not working",
        "does not lock", "doesn't lock", "won't lock", "lock nahi hota", "lock nahi hoti", "lock nahi lagta",
        "dheela", "dheeli", "dheele", "hil raha", "hil rahi", "hil rahe", "hilta", "hilti", "atak*", "phans*", "fans gay*",
        "band nahi hota", "band nahi hoti", "khulta nahi", "khulti nahi", "khul nahi",
        "ढीला", "ढीली", "ढीले", "हिल रहा", "हिल रही", "हिलता", "हिलती", "जाम", "अटक*", "फंस*",
        "बंद नहीं होता", "बंद नहीं होती", "खुलता नहीं", "खुलती नहीं",
        "flicker*", "shaking", "shakes", "keeps running", "running continuously",
        "nahi chal*", "nahin chal*", "chal nahi*", "नहीं चल*", "चल नहीं*",
        "pressure .. weak", "pressure .. low", "pressure .. kam", "kam aata", "kam aa raha", "kam aa rahi",
        "paani .. kam", "pani .. kam", "nali .. band", "naali .. band", "drain .. band",
    )

    /** Checked in this order when more than one type is heard: the most specific wins. */
    val defectPriority: List<Pair<FindingType, List<String>>> = listOf(
        FindingType.HOLLOW_TILE to hollow,
        FindingType.DAMP_PATCH to dampStrong,
        FindingType.CRACK to crack,
        FindingType.UNEVEN_SURFACE to uneven,
        FindingType.FINISH_DEFECT to finish,
        FindingType.OTHER to other,
    )

    /**
     * Words whose type depends on what they are said about: the anchor nearest to the word decides.
     * A leak at a tap or pipe is a plumbing fault but a leak from the ceiling or a wall is damp; a
     * broken handle is a fitting fault, a broken tile or pane is a crack, anything else broken is a
     * finish defect; a stain on the ceiling is damp, elsewhere a finish defect.
     */
    data class ContextualDefect(
        val words: List<String>,
        val anchors: List<Pair<List<String>, FindingType>>,
        val otherwise: FindingType,
    )

    val contextualDefects: List<ContextualDefect> = listOf(
        ContextualDefect(
            leak,
            listOf(ceilingWords to FindingType.DAMP_PATCH, wallOrCeiling to FindingType.DAMP_PATCH, plumbingFixture to FindingType.OTHER),
            FindingType.DAMP_PATCH,
        ),
        ContextualDefect(broken, listOf(fitting to FindingType.OTHER, brittle to FindingType.CRACK), FindingType.FINISH_DEFECT),
        ContextualDefect(stain, listOf(ceilingWords to FindingType.DAMP_PATCH), FindingType.FINISH_DEFECT),
    )

    /**
     * A fitting named with a negation and no defect word means it does not work: "pankha nahi
     * chal raha", "geyser nahi chalta", "no light in the bathroom".
     */
    val fittings: List<String> get() = fitting

    /**
     * Words that cancel a defect when they sit up to [NEGATION_REACH] words before it, in the same
     * clause ("no crack", "bina daraar", "I don't see any crack").
     */
    // Apostrophes split words, so "isn't" arrives as "isn" and "t".
    val negationBefore = setOf(
        "no", "not", "without", "zero", "bina", "बिना", "never", "don", "didn", "doesn", "dont", "cannot",
        "isn", "aren", "wasn", "weren", "hasn", "haven",
    )
    const val NEGATION_REACH = 4

    /**
     * A negation further back than [NEAR_NEGATION] words only reaches the defect through one of
     * these: "I don't see any crack", "koi crack nahi dikha" are denials, but "don't miss this crack"
     * and "no, it's a crack" report one. "never" only negates nearby ("never seen a crack this big").
     */
    const val NEAR_NEGATION = 2
    val negationCarriers = setOf(
        "any", "koi", "कोई", "see", "seen", "saw", "find", "found", "notice", "noticed", "spot", "spotted",
        "dikh*", "dikha*", "दिख*", "mila", "mili", "मिला", "मिली",
    )

    /** After "no" or "nahi", these start a new statement, so the word is an interjection: "no, it's a crack". */
    val interjectionFollowers = setOf(
        "i", "it", "its", "this", "that", "there", "theres", "we", "you", "wait", "actually", "yes",
        "ye", "yeh", "yah", "yahan", "wo", "woh", "ha", "haan", "यह", "ये", "यहां", "हां",
    )

    /** Words that end a clause, so a negation before them does not reach past: "no crack but damp". */
    // "there" starts a new statement after an interjection: "no no, there's a crack".
    val clauseBreaks = setOf("but", "and", "lekin", "par", "magar", "aur", "also", "bhi", "there", "लेकिन", "पर", "मगर", "और")

    /** Words that cancel a defect when they follow it ("daraar nahi hai"). */
    // Apostrophes split words, so "isn't" arrives as "isn" and "t".
    val negationAfter = setOf("nahi", "nahin", "nai", "nahee", "नहीं", "नही", "not", "isn", "aren", "wasn")

    // ---- Surfaces -------------------------------------------------------------------------------

    /** Canonical English label (stored in Finding.surfaceLabel) to the words that mean it. */
    val surfaces: List<Pair<String, List<String>>> = listOf(
        "wall" to listOf("wall*", "deewar*", "diwar*", "deevar*", "divar*", "दीवार*", "दिवार*"),
        "floor" to listOf("floor*", "farsh", "zameen", "jameen", "फर्श", "जमीन", "फ्लोर"),
        "ceiling" to ceilingWords,
        "window" to listOf("window*", "khidki", "khirki", "खिडकी", "विंडो"),
        "door" to listOf("door*", "darwaz*", "darwaaz*", "darvaz*", "darvaaz*", "दरवाज*", "डोर", "chaukhat", "चौखट"),
        "tile" to listOf("tile*", "tiles", "टाइल*"),
        "skirting" to listOf("skirting"),
        "platform" to listOf("platform*", "plateform*", "countertop*", "counter top", "kitchen counter",
            "प्लेटफार्म", "प्लेटफॉर्म", "प्लेटफोर्म"),
        "railing" to listOf("railing*", "reling", "grill*", "रेलिंग", "ग्रिल"),
    )

    // ---- Rooms ----------------------------------------------------------------------------------

    /** Room code prefix (as in inspect/NewInspectionScreen DEFAULT_ROOMS) to the words that mean it. */
    val roomKinds: List<Pair<String, List<String>>> = listOf(
        "LIV" to listOf("living*", "hall", "lounge", "drawing room", "drawing", "baithak", "baithak khana",
            "बैठक", "हॉल", "हाल", "लिविंग*", "ड्राइंग*",
            // The open area by the entrance is part of the living room in the default rooms.
            "foyer", "passage", "corridor", "lobby", "dining*", "डाइनिंग", "पैसेज", "गलियारा"),
        "KIT" to listOf("kitchen*", "rasoi", "rasoighar", "rasoi ghar", "रसोई*", "किचन"),
        "BAL" to listOf("balcony", "balconi", "balkani", "balkoni", "chhajja", "terrace", "बालकनी", "छज्जा",
            "utility balcony", "utility area", "dry balcony", "sit out", "sitout"),
        "BA" to listOf("bathroom*", "bath room", "bath", "toilet*", "washroom*", "restroom", "wc", "snanghar",
            "gusalkhana", "ghusalkhana", "बाथरूम", "टॉयलेट", "शौचालय", "स्नानघर", "गुसलखाना", "वॉशरूम"),
        "BR" to listOf("bedroom*", "bed room", "shayan kaksh", "बेडरूम", "शयनकक्ष", "शयन कक्ष",
            // Bedrooms by who sleeps there: which bedroom is meant still needs a number or the current room.
            "guest room", "kids room", "kid s room", "kids bedroom", "children s room", "childrens room", "child s room",
            "bachon ke kamre", "bachchon ke kamre", "bachon ka kamra", "bachchon ka kamra", "baccho ka kamra",
            "बच्चों के कमरे", "बच्चों का कमरा", "गेस्ट रूम"),
        // Rooms the default inspection does not have. Naming one gives "no such room" instead of
        // filing the finding in the current room. A room the user created with this name still
        // matches by its own name first.
        // Only with a word for "room": "crack near the study table" or "mandir ke upar seelan" is
        // about furniture in the current room. "Store" alone is still the store room.
        "PUJ" to roomWords("pooja", "puja", "mandir") + listOf("prayer room", "पूजा घर", "पूजा रूम", "पूजा कमरा",
            "पूजा कमरे", "पूजा का कमरा", "पूजा के कमरे", "पूजा वाला कमरा", "पूजा वाले कमरे", "मंदिर वाला कमरा", "मंदिर वाले कमरे"),
        "STO" to listOf("store", "storeroom", "स्टोर*", "भंडार*") + roomWords("store"),
        "SRV" to roomWords("servant", "servants", "maid", "naukar") + listOf("servant quarter*", "servant s room", "maid s room", "सर्वेंट रूम"),
        "STU" to roomWords("study") + listOf("स्टडी रूम", "स्टडी का कमरा"),
        "UTL" to listOf("utility room"),
    )

    /** "study room", "pooja ghar", "mandir wala kamra", "puja ke kamre": words that name a room only with "room". */
    private fun roomWords(vararg bases: String): List<String> = bases.flatMap { b ->
        listOf("$b room", "$b ghar") +
            listOf("", "ka ", "ke ", "ki ", "wala ", "wale ", "vala ", "vale ").flatMap { c -> listOf("$b ${c}kamra", "$b ${c}kamre") }
    }

    /**
     * Words after a room that say it is finished, so it is not the target: "kitchen ho gaya, ab balcony".
     * They must follow the room directly, past [roomDoneFillers] only: in "crack in the bedroom wall
     * over the bathroom door" the bedroom is not being left.
     */
    val roomDoneWords: List<String> = listOf(
        "done", "finished", "complete", "completed", "over", "ho gaya", "ho gayi", "ho gya", "ho gyi", "khatam",
        "हो गया", "हो गई", "हो गयी", "खत्म",
    )

    val roomDoneFillers: Set<String> = setOf(
        "is", "s", "has", "been", "now", "ka", "ki", "ke", "kaam", "wala", "wali", "check", "checking", "inspection",
        "bhi", "toh", "to", "का", "की", "के", "काम", "भी", "तो",
    )

    /** Said with a fitting, these mean it works: "the fan is fine, no noise" is not a fault. */
    val okWords: Set<String> = setOf(
        "fine", "ok", "okay", "good", "perfect", "theek", "thik", "theekh", "sahi", "badhiya", "accha", "achha",
        "ठीक", "सही", "बढ़िया", "अच्छा",
    )

    /**
     * "Kamra" just means "room": "is kamre mein seelan hai" names no room (the current one is
     * meant). Only with a number ("doosra kamra", "kamra 2") does it pick a numbered bedroom.
     */
    val genericRoomWords: List<String> = listOf("kamra", "kamre", "kamara", "कमरा", "कमरे")

    /** Words right after a room that make it the starting point, not the target: "kitchen se bedroom". */
    val fromWords: Set<String> = setOf("se", "से")

    /**
     * Words a recogniser writes for "two" right after a room ("bedroom too"). At the end of a
     * finding they mean "also" ("crack in the bedroom too"); elsewhere they are 2.
     */
    val soundsLikeTwo: Set<String> = setOf("too")

    /** Number words next to a room word: "bedroom 2", "doosra kamra", "बेडरूम दो". */
    val numberWords: Map<String, Int> = mapOf(
        "one" to 1, "first" to 1, "1st" to 1, "ek" to 1, "pehla" to 1, "pahla" to 1, "pehle" to 1, "pahle" to 1,
        "एक" to 1, "पहला" to 1, "पहले" to 1,
        "two" to 2, "second" to 2, "2nd" to 2, "do" to 2, "doosra" to 2, "dusra" to 2, "doosre" to 2,
        "dusre" to 2, "दो" to 2, "दूसरा" to 2, "दूसरे" to 2,
        "three" to 3, "third" to 3, "3rd" to 3, "teen" to 3, "teesra" to 3, "tisra" to 3, "teesre" to 3,
        "तीन" to 3, "तीसरा" to 3, "तीसरे" to 3,
        "four" to 4, "fourth" to 4, "char" to 4, "chaar" to 4, "chautha" to 4, "चार" to 4, "चौथा" to 4,
    )
}
