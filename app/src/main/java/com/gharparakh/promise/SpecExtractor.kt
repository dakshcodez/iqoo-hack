package com.gharparakh.promise

import com.gharparakh.voice.LlmEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class ExtractedRoomSpecs(
    val room: String,
    val requirements: List<ExtractedSpecRequirement>,
)

@Serializable
data class ExtractedSpecRequirement(
    val item: String,
    val quantity: Int? = null,
    val brand: String? = null,
    val dimensions: String? = null,
    val material: String? = null,
    val finish: String? = null,
    val installationRequirement: String? = null,
    val rawExcerpt: String = "",
)

/**
 * Extracts structured property specifications from Indian English builder specification documents
 * (RERA Agreement Annexures, Schedule of Finishes, brochures) with strict anti-hallucination validation.
 */
object SpecExtractor {
    val jsonFormat = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val ROOM_PATTERNS = listOf(
        "Living room" to Regex("\\b(living\\s*/?\\s*dining|living\\s+room|drawing\\s+room|hall|foyer)\\b", RegexOption.IGNORE_CASE),
        "Kitchen" to Regex("\\b(kitchen|utility\\s+kitchen)\\b", RegexOption.IGNORE_CASE),
        "Bedroom 1" to Regex("\\b(master\\s+bedroom|bedroom\\s*[-#]?\\s*1|mbr)\\b", RegexOption.IGNORE_CASE),
        "Bedroom 2" to Regex("\\b(bedroom\\s*[-#]?\\s*2|guest\\s+bedroom|children'?s?\\s+bedroom|other\\s+bedrooms?)\\b", RegexOption.IGNORE_CASE),
        "Bathroom 1" to Regex("\\b(master\\s+toilet|master\\s+bath(room)?|bath(room)?\\s*[-#]?\\s*1|common\\s+toilet|toilets?|bathrooms?)\\b", RegexOption.IGNORE_CASE),
        "Balcony" to Regex("\\b(balcon(y|ies)|sit[ -]?out|deck|utility\\s+balcony)\\b", RegexOption.IGNORE_CASE),
    )

    private val BRAND_TOKENS = listOf(
        "Jaquar", "Hindware", "Kohler", "Cera", "Parryware", "Grohe", "Roca",
        "Kajaria", "Somany", "Nitco", "Johnson", "Orientbell", "RAK",
        "Havells", "Legrand", "Schneider", "Anchor", "Roma", "Panasonic", "Polycab", "Finolex", "Wipro",
        "Crompton", "Atomberg", "Orient", "Bajaj", "Usha",
        "Carysil", "Nirali", "Franke", "Faber", "Elica",
        "Godrej", "Dorset", "Yale", "Europa",
        "Fenesta", "Saint-Gobain", "Modiguard", "AIS",
        "Asian Paints", "Berger", "Dulux", "Nerolac",
    )

    private val ITEM_PATTERNS = listOf(
        "Sink" to Regex("\\b(kitchen\\s+sink|sink\\s+bowl|sink)\\b", RegexOption.IGNORE_CASE),
        "Exhaust fan" to Regex("\\b(exhaust\\s+fan(\\s+point|\\s+provision)?)\\b", RegexOption.IGNORE_CASE),
        "Ceiling fan" to Regex("\\b(ceiling\\s+fan(\\s+point)?)\\b", RegexOption.IGNORE_CASE),
        "Electrical points" to Regex("\\b(electrical\\s+points?|power\\s+points?|plug\\s+points?|modular\\s+switches|sockets?|16\\s*a\\s*(and|/|&)?\\s*6\\s*a\\s+points?)\\b", RegexOption.IGNORE_CASE),
        "Switchboard" to Regex("\\b(switch\\s*boards?|distribution\\s+board|mcb|elcb)\\b", RegexOption.IGNORE_CASE),
        "Countertop" to Regex("\\b(counter\\s*top|kitchen\\s+platform|cooking\\s+platform|platform)\\b", RegexOption.IGNORE_CASE),
        "Flooring tiles" to Regex("\\b(flooring|floor\\s+tiles?|vitrified\\s+tiles?|anti[- ]?skid\\s+(ceramic\\s+)?tiles?)\\b", RegexOption.IGNORE_CASE),
        "Wall dado tiles" to Regex("\\b(wall\\s+dado|dado\\s+tiles?|glazed\\s+wall\\s+tiles?|ceramic\\s+dado)\\b", RegexOption.IGNORE_CASE),
        "Tap / CP fittings" to Regex("\\b(cp\\s+fittings?|taps?|wall\\s+mixer|diverter|pillar\\s+cock|bib\\s+cock|faucets?)\\b", RegexOption.IGNORE_CASE),
        "Western commode (EWC)" to Regex("\\b(ewc|western\\s+commode|wall[- ]?hung\\s+wc|water\\s+closet)\\b", RegexOption.IGNORE_CASE),
        "Wash basin" to Regex("\\b(wash\\s*basin|counter\\s+basin|pedestal\\s+basin)\\b", RegexOption.IGNORE_CASE),
        "Shower fixture" to Regex("\\b(overhead\\s+shower|hand\\s+shower|shower\\s+arm)\\b", RegexOption.IGNORE_CASE),
        "Geyser provision" to Regex("\\b(geyser\\s+(point|provision|unit)|water\\s+heater)\\b", RegexOption.IGNORE_CASE),
        "AC provision" to Regex("\\b(split\\s+ac\\s+(point|provision)|ac\\s+point|air\\s+conditioner\\s+point)\\b", RegexOption.IGNORE_CASE),
        "Chimney / Hob point" to Regex("\\b(chimney\\s+(point|provision)?|electric\\s+chimney|hob\\s+point)\\b", RegexOption.IGNORE_CASE),
        "Main entrance door" to Regex("\\b(main\\s+(entrance\\s+)?door)\\b", RegexOption.IGNORE_CASE),
        "Internal door" to Regex("\\b(internal\\s+doors?|bedroom\\s+doors?|bathroom\\s+doors?|flush\\s+doors?|flush\\s+shutters?)\\b", RegexOption.IGNORE_CASE),
        "Window" to Regex("\\b(sliding\\s+windows?|upvc\\s+windows?|aluminium\\s+windows?|windows?)\\b", RegexOption.IGNORE_CASE),
        "Balcony railing" to Regex("\\b(balcony\\s+railing|ms\\s+railing|ss\\s+railing|glass\\s+railing|railing)\\b", RegexOption.IGNORE_CASE),
    )

    private val MATERIAL_PATTERNS = listOf(
        "Stainless steel" to Regex("\\b(stainless\\s+steel|ss\\s*304|s\\.s\\.)\\b", RegexOption.IGNORE_CASE),
        "Granite" to Regex("\\b(black\\s+granite|jet\\s+black\\s+granite|granite)\\b", RegexOption.IGNORE_CASE),
        "Quartz" to Regex("\\b(quartz)\\b", RegexOption.IGNORE_CASE),
        "Marble" to Regex("\\b(italian\\s+marble|marble)\\b", RegexOption.IGNORE_CASE),
        "Vitrified" to Regex("\\b(vitrified)\\b", RegexOption.IGNORE_CASE),
        "Ceramic" to Regex("\\b(ceramic)\\b", RegexOption.IGNORE_CASE),
        "Teak wood" to Regex("\\b(teak\\s+wood|burma\\s+teak)\\b", RegexOption.IGNORE_CASE),
        "Hardwood" to Regex("\\b(hard\\s*wood|sal\\s+wood|engineered\\s+wood)\\b", RegexOption.IGNORE_CASE),
        "UPVC" to Regex("\\b(upvc)\\b", RegexOption.IGNORE_CASE),
        "Aluminium" to Regex("\\b(anodized\\s+aluminium|powder[- ]?coated\\s+aluminium|aluminium)\\b", RegexOption.IGNORE_CASE),
        "Toughened glass" to Regex("\\b(toughened\\s+glass)\\b", RegexOption.IGNORE_CASE),
        "Copper" to Regex("\\b(copper(\\s+wiring)?)\\b", RegexOption.IGNORE_CASE),
        "Brass / Chrome-plated" to Regex("\\b(brass|chrome[- ]?plated|\\bcp\\b)\\b", RegexOption.IGNORE_CASE),
    )

    private val FINISH_PATTERNS = listOf(
        "Double-charged" to Regex("\\b(double[- ]?charged)\\b", RegexOption.IGNORE_CASE),
        "Anti-skid" to Regex("\\b(anti[- ]?skid|matt\\s+anti[- ]?skid)\\b", RegexOption.IGNORE_CASE),
        "Laminated" to Regex("\\b(both[- ]?side\\s+laminated|laminated|veneer\\s+finish)\\b", RegexOption.IGNORE_CASE),
        "Polished" to Regex("\\b(mirror\\s+polished|granite\\s+polished|polished)\\b", RegexOption.IGNORE_CASE),
        "Acrylic emulsion" to Regex("\\b(acrylic\\s+emulsion|plastic\\s+emulsion|luster\\s+paint)\\b", RegexOption.IGNORE_CASE),
        "Powder-coated" to Regex("\\b(powder[- ]?coated)\\b", RegexOption.IGNORE_CASE),
    )

    private val INSTALL_PATTERNS = listOf(
        "Wall-hung" to Regex("\\b(wall[- ]?hung|wall[- ]?mounted)\\b", RegexOption.IGNORE_CASE),
        "With mosquito mesh" to Regex("\\b(with\\s+mosquito\\s+(mesh|shutter)|mosquito\\s+mesh)\\b", RegexOption.IGNORE_CASE),
        "With drainboard" to Regex("\\b(with\\s+drain\\s*board|single\\s+bowl\\s+with\\s+drain\\s*board)\\b", RegexOption.IGNORE_CASE),
        "Concealed FR/FRLS wiring" to Regex("\\b(concealed\\s+(frls\\s+|fr\\s+|copper\\s+)*wiring)\\b", RegexOption.IGNORE_CASE),
        "2 ft dado height" to Regex("\\b(up\\s*to\\s*2\\s*(ft|feet)|up\\s*to\\s*7\\s*(ft|feet)|lintel\\s+level)\\b", RegexOption.IGNORE_CASE),
    )

    private val DIMENSION_REGEX = Regex(
        "\\b(\\d{2,4}\\s*[xX×]\\s*\\d{2,4}\\s*(mm|cm|ft)?|\\d{2,3}\\s*mm\\s+thick|\\d+[- ]?track)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val QUANTITY_REGEXES = listOf(
        Regex("\\b(\\d{1,2})\\s*(?:nos?\\.?|numbers?|points?|units?|sets?|fans?|taps?|sinks?)\\b", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,;:\\s])(\\d{1,2})\\s+(?:[a-zA-Z-]+\\s+){0,4}(?:fan|sink|tap|point|socket|switch|window|door|commode|ewc|basin|geyser|railing|chimney)s?\\b", RegexOption.IGNORE_CASE),
    )

    private val WORD_QUANTITIES = mapOf(
        "single" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
    )

    /** Deterministic offline extraction of room-wise requirements from Indian English specification text. */
    fun extractDeterministic(documentText: String, validRoomNames: List<String> = emptyList()): List<ExtractedRoomSpecs> {
        val grouped = LinkedHashMap<String, MutableList<ExtractedSpecRequirement>>()
        var currentRoom = validRoomNames.firstOrNull() ?: "General / All Rooms"

        val lines = documentText
            .replace("\r\n", "\n")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        for (line in lines) {
            // Check if the line starts with a room heading like "Kitchen:" or "3. Master Bathroom -"
            val headerSplit = line.split(Regex("[:\\-–]"), limit = 2)
            val matchedHeaderRoom = detectRoom(headerSplit[0], validRoomNames)
            val body: String
            if (matchedHeaderRoom != null && headerSplit.size == 2 && headerSplit[0].length <= 42) {
                currentRoom = matchedHeaderRoom
                body = headerSplit[1].trim()
            } else if (matchedHeaderRoom != null && line.length <= 36 && ITEM_PATTERNS.none { it.second.containsMatchIn(line) }) {
                currentRoom = matchedHeaderRoom
                continue
            } else {
                detectRoom(line, validRoomNames)?.let { currentRoom = it }
                body = line
            }
            if (body.isBlank()) continue

            // Split compound sentences on semicolons, bullets, or conjunctions introducing a new numbered item
            val clauses = body.split(
                Regex("[;•|]|,\\s+(?=\\d+\\s+|one\\s+|two\\s+|four\\s+|branded\\s+|granite\\s+|exhaust\\s+|ceiling\\s+)|\\s+(?:and|with)\\s+(?=\\d+\\s+(?:nos?\\.?\\s+)?[a-zA-Z])", RegexOption.IGNORE_CASE),
            )
                .map { it.trim().trimStart('-', '*', '•', '.') }
                .filter { it.length >= 4 }
                .flatMap { splitOnItemConjunction(it) }

            for (clause in clauses) {
                val clauseRoom = detectRoom(clause, validRoomNames) ?: currentRoom
                val matchedItems = ITEM_PATTERNS.filter { (_, rx) -> rx.containsMatchIn(clause) }
                if (matchedItems.isEmpty()) continue

                val brands = BRAND_TOKENS.filter { brand ->
                    Regex("\\b${Regex.escape(brand)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(clause)
                }
                val brandStr = brands.distinct().joinToString(" / ").ifEmpty {
                    if (Regex("\\bbranded\\b", RegexOption.IGNORE_CASE).containsMatchIn(clause)) "Branded (unspecified)" else null
                }
                val dimStr = DIMENSION_REGEX.find(clause)?.value?.replace(Regex("\\s+"), " ")?.trim()
                val matStr = MATERIAL_PATTERNS.firstOrNull { it.second.containsMatchIn(clause) }?.first
                val finStr = FINISH_PATTERNS.firstOrNull { it.second.containsMatchIn(clause) }?.first
                val instStr = INSTALL_PATTERNS.firstOrNull { it.second.containsMatchIn(clause) }?.first
                val qty = extractQuantity(clause)

                // Keep the most specific item match per clause (avoid duplicate "Flooring tiles" + "Electrical points" unless both truly appear)
                for ((itemName, _) in matchedItems.take(2)) {
                    val list = grouped.getOrPut(clauseRoom) { mutableListOf() }
                    if (list.none { it.item.equals(itemName, ignoreCase = true) && it.rawExcerpt == clause }) {
                        list += ExtractedSpecRequirement(
                            item = itemName,
                            quantity = qty,
                            brand = brandStr,
                            dimensions = dimStr,
                            material = matStr,
                            finish = finStr,
                            installationRequirement = instStr,
                            rawExcerpt = clause.take(220),
                        )
                    }
                }
            }
        }
        return grouped.map { (room, reqs) -> ExtractedRoomSpecs(room, reqs) }
    }

    /**
     * Optional on-device LLM extraction (Qwen3-0.6B via LiteRT-LM) with strict anti-hallucination
     * validation: every output JSON field is validated against [documentText], and any ungrounded
     * value is stripped; if parsing fails or finds nothing, falls back to [extractDeterministic].
     */
    suspend fun extractWithLlmOrFallback(
        documentText: String,
        llm: LlmEngine?,
        validRoomNames: List<String> = emptyList(),
    ): List<ExtractedRoomSpecs> {
        val deterministic = extractDeterministic(documentText, validRoomNames)
        if (llm == null || documentText.isBlank()) return deterministic

        val systemPrompt = """
            Extract property specifications from the user's builder document into strict JSON array format ONLY.
            Never invent missing specifications, quantities, brands or materials. Omit unknown fields.
            Schema: [{"room":"Kitchen","requirements":[{"item":"Sink","quantity":1,"brand":"Carysil","material":"Stainless steel","dimensions":"600x450 mm","finish":"Matt"}]}]
        """.trimIndent()
        val rawReply = runCatching {
            llm.generate(systemPrompt, documentText.take(1800), maxOutputTokens = 512)
        }.getOrNull() ?: return deterministic

        val parsed = parseAndValidateLlmJson(rawReply, documentText)
        return if (parsed.isNotEmpty()) parsed else deterministic
    }

    /**
     * Validates generated JSON and strips any brand, material, dimension or finish that does not
     * actually appear in [sourceDocument] so the LLM can never invent specifications.
     */
    fun parseAndValidateLlmJson(rawReply: String, sourceDocument: String): List<ExtractedRoomSpecs> {
        val start = rawReply.indexOf('[')
        val end = rawReply.lastIndexOf(']')
        if (start < 0 || end <= start) {
            // Try single room object {"room": ...}
            val oStart = rawReply.indexOf('{')
            val oEnd = rawReply.lastIndexOf('}')
            if (oStart < 0 || oEnd <= oStart) return emptyList()
            val single = runCatching {
                jsonFormat.decodeFromString<ExtractedRoomSpecs>(rawReply.substring(oStart, oEnd + 1))
            }.getOrNull() ?: return emptyList()
            return validateSpecsAgainstSource(listOf(single), sourceDocument)
        }
        val list = runCatching {
            jsonFormat.decodeFromString<List<ExtractedRoomSpecs>>(rawReply.substring(start, end + 1))
        }.getOrDefault(emptyList())
        return validateSpecsAgainstSource(list, sourceDocument)
    }

    fun validateSpecsAgainstSource(specs: List<ExtractedRoomSpecs>, sourceDocument: String): List<ExtractedRoomSpecs> {
        val normDoc = sourceDocument.lowercase(Locale.US).replace(Regex("\\s+"), " ")
        fun grounded(value: String?): String? {
            val v = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) && !it.equals("unknown", true) } ?: return null
            // Every major word (>= 3 chars) or brand token must appear in sourceDocument
            val tokens = v.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
            return if (tokens.isNotEmpty() && tokens.all { normDoc.contains(it) }) v else null
        }

        return specs.mapNotNull { roomSpec ->
            val validReqs = roomSpec.requirements.mapNotNull { req ->
                val item = req.item.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                // At least one keyword of item must appear in the source text
                val itemTokens = item.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
                if (itemTokens.isEmpty() || itemTokens.none { normDoc.contains(it) }) return@mapNotNull null
                val qty = req.quantity?.takeIf { q ->
                    q in 1..99 && (normDoc.contains(q.toString()) || WORD_QUANTITIES.entries.any { it.value == q && normDoc.contains(it.key) })
                }
                ExtractedSpecRequirement(
                    item = item,
                    quantity = qty,
                    brand = grounded(req.brand),
                    dimensions = grounded(req.dimensions),
                    material = grounded(req.material),
                    finish = grounded(req.finish),
                    installationRequirement = grounded(req.installationRequirement),
                    rawExcerpt = req.rawExcerpt.ifBlank { item },
                )
            }
            if (validReqs.isEmpty()) null else ExtractedRoomSpecs(roomSpec.room.trim().ifEmpty { "General" }, validReqs)
        }
    }

    fun toPrettyJson(specs: List<ExtractedRoomSpecs>): String = jsonFormat.encodeToString(specs)

    private fun extractQuantity(clause: String): Int? {
        for (rx in QUANTITY_REGEXES) {
            val m = rx.find(clause)
            if (m != null) {
                val n = m.groupValues[1].toIntOrNull()
                if (n != null && n in 1..50) return n
            }
        }
        val lower = clause.lowercase(Locale.US)
        for ((word, num) in WORD_QUANTITIES) {
            // Avoid "double-charged" or "single-lever" counting as item count unless followed by an item noun
            if (Regex("\\b$word\\s+(ceiling|exhaust|electrical|branded|stainless|sink|fan|tap|window|door)").containsMatchIn(lower)) {
                return num
            }
        }
        return null
    }

    /**
     * Splits "electrical points (Havells) and ceramic wall dado tiles up to 2 ft" into two clauses
     * when the text on each side of "and" / "with" names a different item, so one item's brand,
     * material or height is not attributed to the other. Keeps "CP fittings and wall mixer taps"
     * whole, since both sides name the same item.
     */
    private fun splitOnItemConjunction(clause: String): List<String> {
        val at = Regex("\\s+(?:and|with)\\s+", RegexOption.IGNORE_CASE).findAll(clause).firstOrNull { m ->
            val left = firstItem(clause.substring(0, m.range.first))
            val right = firstItem(clause.substring(m.range.last + 1))
            left != null && right != null && left != right
        } ?: return listOf(clause)
        val head = clause.substring(0, at.range.first).trim()
        val tail = clause.substring(at.range.last + 1).trim()
        return listOf(head) + splitOnItemConjunction(tail)
    }

    private fun firstItem(text: String): String? =
        ITEM_PATTERNS.firstOrNull { (_, rx) -> rx.containsMatchIn(text) }?.first

    private fun detectRoom(text: String, validRoomNames: List<String>): String? {
        for (roomName in validRoomNames) {
            if (text.contains(roomName, ignoreCase = true)) return roomName
        }
        for ((canonical, rx) in ROOM_PATTERNS) {
            if (rx.containsMatchIn(text)) {
                // Map to inspection's actual room name if a close match exists
                return validRoomNames.firstOrNull { it.equals(canonical, ignoreCase = true) }
                    ?: validRoomNames.firstOrNull { canonical.startsWith("Bathroom") && it.contains("Bath", true) }
                    ?: validRoomNames.firstOrNull { canonical.startsWith("Bedroom 1") && it.contains("Bedroom 1", true) }
                    ?: canonical
            }
        }
        return null
    }

    /** Realistic Indian RERA Schedule of Finishes sample text for offline demo walkthroughs. */
    const val SAMPLE_INDIAN_BUILDER_SPEC = """
SCHEDULE OF SPECIFICATIONS & FINISHES (ANNEXURE-B)

Living Room:
- 800x800 mm double-charged vitrified tiles flooring (Kajaria / Somany);
- 2 nos. ceiling fan points and 6 nos. modular electrical points (Havells / Legrand);
- Main entrance door with teak wood frame and 35 mm laminated flush shutter with Godrej night latch.

Kitchen:
- Jet black granite countertop platform with 1 stainless steel sink with drainboard (Carysil / Nirali);
- 1 exhaust fan point and 1 electric chimney point;
- 4 nos. 16A/6A modular electrical points (Havells / Legrand) and ceramic wall dado tiles up to 2 ft.

Bedroom 1:
- 600x600 mm vitrified tiles flooring (Kajaria);
- 1 ceiling fan, 1 split AC point and 4 electrical points;
- UPVC 3-track sliding windows with mosquito mesh (Fenesta).

Bathroom 1:
- 300x300 mm anti-skid ceramic floor tiles;
- Branded CP fittings and wall mixer taps (Jaquar / Hindware);
- 1 wall-hung western commode (EWC), 1 wash basin and 1 geyser provision.

Balcony:
- Anti-skid ceramic tiles and 1 toughened glass railing.
"""
}
