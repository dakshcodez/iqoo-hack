package com.gharparakh.fixture

import com.gharparakh.data.FindingType
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.PromiseRequirement
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class FixtureCategory(val title: String) {
    ELECTRICAL("Electrical"),
    DOOR_WINDOW("Doors & Windows"),
    PLUMBING("Plumbing"),
    APPLIANCE("Appliances"),
}

enum class FixtureOpStatus(val label: String) {
    UNTESTED("Untested"),
    WORKING("Working"),
    NOT_WORKING("Not working"),
    INTERMITTENT("Intermittent"),
    DAMAGED("Damaged"),
}

data class SwitchboardScanCue(
    val likelySwitchboard: Boolean,
    val estimatedSocketHoles: Int,
    val detectedBrand: String?,
    val ratingTokens: List<String>,
    val note: String,
)

/**
 * Pure-Kotlin commissioning logic, room templates, safety rules, and camera switchboard cues
 * for FixtureCheck (Phase 5).
 */
object FixtureCommissioningLogic {

    /** Mandatory electrical safety notice: never instruct buyers to open panels or touch wiring. */
    const val ELECTRICAL_SAFETY_RULE =
        "SAFETY FIRST: Test only closed consumer switches and standard plug-in socket testers. " +
            "NEVER open electrical panels, distribution boards, or touch exposed wiring."

    const val LOCK_HONESTY_RULE =
        "Microphone audio documents hinge squeaks, frame scraping, or latch clicks as evidence; " +
            "it cannot independently certify lock security. User confirmation is mandatory."

    /**
     * The room's promise that a check should be compared against, as one line ("6x Electrical
     * points [Havells / Legrand]"), or null if the room has none for it. A main door is matched to
     * the main entrance door promise and a room door to an internal door, never the other way.
     */
    fun promisedSpecFor(category: FixtureCategory, fixtureName: String, roomPromises: List<PromiseRequirement>): String? {
        fun matchSpec(keyword: String): String? =
            roomPromises.firstOrNull { it.itemName.contains(keyword, ignoreCase = true) }?.let { p ->
                listOfNotNull(
                    p.expectedQuantity?.let { "${it}x" },
                    p.itemName,
                    p.expectedBrand?.let { "[$it]" },
                    p.expectedMaterial,
                ).joinToString(" ")
            }
        return when (category) {
            FixtureCategory.ELECTRICAL -> matchSpec("electrical") ?: matchSpec("switch")
            FixtureCategory.DOOR_WINDOW -> when {
                fixtureName.contains("window", true) -> matchSpec("window")
                fixtureName.contains("entrance", true) -> matchSpec("main entrance door")
                else -> matchSpec("internal door")
            }
            FixtureCategory.PLUMBING -> matchSpec("tap") ?: matchSpec("sink") ?: matchSpec("commode")
            FixtureCategory.APPLIANCE -> matchSpec("fan") ?: matchSpec("chimney") ?: matchSpec("geyser")
        }
    }

    fun defaultChecksForRoom(
        inspectionId: String,
        roomId: String,
        roomCode: String,
        roomPromises: List<PromiseRequirement> = emptyList(),
    ): List<FixtureCommissionCheck> {
        val code = roomCode.uppercase(Locale.US)
        val templates = buildList {
            // Electrical in every room
            add(Triple(FixtureCategory.ELECTRICAL, "Main modular switchboard & 6A sockets", 4))
            if (code.startsWith("KIT") || code.startsWith("BA") || code.startsWith("BR")) {
                add(Triple(FixtureCategory.ELECTRICAL, "16A high-load power socket switch", 1))
            }
            // Doors & Windows
            add(Triple(FixtureCategory.DOOR_WINDOW, if (code.startsWith("LIV")) "Main entrance door & latch" else "Room door, hinges & latch", null))
            if (!code.startsWith("BA")) {
                add(Triple(FixtureCategory.DOOR_WINDOW, "Sliding / casement window & lock", null))
            }
            // Plumbing (Kitchen, Bathroom, Balcony)
            if (code.startsWith("KIT")) {
                add(Triple(FixtureCategory.PLUMBING, "Kitchen sink tap flow & under-sink P-trap leak check", null))
                add(Triple(FixtureCategory.APPLIANCE, "Exhaust fan / Electric chimney", 1))
            } else if (code.startsWith("BA") && !code.startsWith("BAL")) {
                add(Triple(FixtureCategory.PLUMBING, "Wash basin tap, wall mixer & shower flow", null))
                add(Triple(FixtureCategory.PLUMBING, "Western commode (EWC) flush & floor trap drainage", null))
                add(Triple(FixtureCategory.APPLIANCE, "Exhaust fan / Water heater (Geyser)", 1))
            } else if (code.startsWith("BAL")) {
                add(Triple(FixtureCategory.PLUMBING, "Balcony storm-water floor drain flow", null))
            } else {
                add(Triple(FixtureCategory.APPLIANCE, "Ceiling fan / AC indoor unit", 1))
            }
        }

        val now = System.currentTimeMillis()
        return templates.map { (cat, name, pts) ->
            val specHint = promisedSpecFor(cat, name, roomPromises)
            FixtureCommissionCheck(
                id = UUID.randomUUID().toString(),
                inspectionId = inspectionId,
                roomId = roomId,
                category = cat.name,
                fixtureName = name,
                totalPoints = pts,
                workingPoints = pts,
                status = FixtureOpStatus.UNTESTED.name,
                promisedSpec = specHint,
                updatedAt = now,
            )
        }
    }

    /**
     * Heuristic switchboard identification from a downscaled grayscale luma grid (`w x h`, 0..255)
     * combined with OCR text tokens. Looks for a bright/framed rectangular plate region containing
     * compact dark socket pin-cavities plus rating markings (`6A`, `16A`, `240V`) or switch brands.
     */
    fun analyzeSwitchboardImage(
        luma: IntArray,
        width: Int,
        height: Int,
        ocrText: String,
        detectedBrand: String?,
    ): SwitchboardScanCue {
        var edgeHits = 0
        var darkPinClusters = 0
        val innerX0 = width / 6
        val innerX1 = width * 5 / 6
        val innerY0 = height / 6
        val innerY1 = height * 5 / 6

        for (y in innerY0 until innerY1 - 1 step 2) {
            for (x in innerX0 until innerX1 - 1 step 2) {
                val idx = y * width + x
                val v = luma[idx]
                val dx = abs(v - luma[idx + 1])
                val dy = abs(v - luma[idx + width])
                if (dx + dy > 55) edgeHits++
                // Socket pin holes appear as very dark spots surrounded by lighter faceplate plastic
                if (v < 38 && luma[idx - 1] > 110) darkPinClusters++
            }
        }
        val sampled = ((innerX1 - innerX0) / 2 * (innerY1 - innerY0) / 2).coerceAtLeast(1)
        val edgeDensity = edgeHits.toDouble() / sampled
        val ratings = Regex("\\b(6\\s*A|16\\s*A|20\\s*A|25\\s*A|240\\s*V|MCB)\\b", RegexOption.IGNORE_CASE)
            .findAll(ocrText)
            .map { it.value.uppercase(Locale.US).replace(" ", "") }
            .distinct()
            .toList()

        val estimatedSockets = (darkPinClusters / 6).coerceIn(0, 8)
        val likely = detectedBrand != null || ratings.isNotEmpty() || (edgeDensity in 0.06..0.42 && estimatedSockets >= 1)
        val note = when {
            likely && detectedBrand != null -> "Switchboard plate identified (brand: $detectedBrand${if (ratings.isNotEmpty()) ", ${ratings.joinToString()}" else ""})"
            likely -> "Modular switchboard faceplate cues detected (~${estimatedSockets.coerceAtLeast(1)} socket modules); confirm point count below."
            else -> "Photo captured; verify total and working electrical points manually."
        }
        return SwitchboardScanCue(likely, estimatedSockets, detectedBrand, ratings, note)
    }

    /** True if this commissioning check represents a defect or specification mismatch that belongs in Findings. */
    fun shouldCreateFinding(item: FixtureCommissionCheck): Boolean {
        val status = runCatching { FixtureOpStatus.valueOf(item.status) }.getOrDefault(FixtureOpStatus.UNTESTED)
        if (status == FixtureOpStatus.NOT_WORKING || status == FixtureOpStatus.INTERMITTENT || status == FixtureOpStatus.DAMAGED) {
            return true
        }
        if (status == FixtureOpStatus.WORKING && item.totalPoints != null && item.workingPoints != null && item.workingPoints < item.totalPoints) {
            return true
        }
        // Appliance brand mismatch against promised builder spec
        val spec = item.promisedSpec
        val brand = item.brand
        if (status == FixtureOpStatus.WORKING && !spec.isNullOrBlank() && !brand.isNullOrBlank() && spec.contains("[")) {
            val promisedPart = spec.substringAfter('[').substringBefore(']')
            val promisedTokens = promisedPart.split(Regex("[/,&]")).map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
            if (promisedTokens.isNotEmpty() && promisedTokens.none { brand.lowercase(Locale.US).contains(it) }) {
                return true
            }
        }
        return false
    }

    fun findingTypeFor(item: FixtureCommissionCheck): FindingType = when (item.category) {
        FixtureCategory.PLUMBING.name -> {
            if (item.notes.contains("leak", ignoreCase = true) || item.notes.contains("seep", ignoreCase = true)) {
                FindingType.DAMP_PATCH
            } else {
                FindingType.OTHER
            }
        }
        FixtureCategory.DOOR_WINDOW.name -> {
            if (item.status == FixtureOpStatus.DAMAGED.name) FindingType.FINISH_DEFECT else FindingType.OTHER
        }
        else -> FindingType.OTHER
    }

    fun formatObservedSummary(item: FixtureCommissionCheck): String {
        val status = runCatching { FixtureOpStatus.valueOf(item.status) }.getOrDefault(FixtureOpStatus.UNTESTED)
        val parts = mutableListOf(status.label)
        if (item.totalPoints != null && item.workingPoints != null) {
            parts += "${item.workingPoints}/${item.totalPoints} points functional"
        }
        item.brand?.takeIf { it.isNotBlank() }?.let { parts += "Brand: $it" }
        item.modelNumber?.takeIf { it.isNotBlank() }?.let { parts += "Model: $it" }
        item.serialNumber?.takeIf { it.isNotBlank() }?.let { parts += "S/N: $it" }
        item.notes.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(" · ")
    }
}
