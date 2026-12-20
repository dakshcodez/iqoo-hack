package com.gharparakh.promise

import com.gharparakh.data.PromiseRequirement
import java.util.Locale

/** Exact four comparison states defined in Phase 4.4. */
enum class PromiseStatus(val label: String) {
    MATCHED("Matched"),
    MISSING("Missing"),
    POSSIBLE_MISMATCH("Possible mismatch"),
    REQUIRES_MANUAL_VERIFICATION("Manual verification"),
}

data class PropertyObservation(
    val itemPresent: Boolean?, // null = not inspected yet, false = missing, true = observed
    val observedQuantity: Int? = null,
    val ocrText: String? = null,
    val observedBrandOverride: String? = null,
    val detectedSceneItems: List<String> = emptyList(),
    /** True ONLY when the inspector physically verified material/invoice (never set by camera alone). */
    val userConfirmedMaterial: Boolean = false,
    /** True when the inspector physically read and confirmed the brand engraving/box. */
    val userConfirmedBrand: Boolean = false,
    val notes: String = "",
)

data class ComparisonVerdict(
    val status: PromiseStatus,
    val observedSummary: String,
    val explanation: String,
)

/**
 * Contract-vs-Reality comparison engine (Phase 4.4).
 *
 * Strictly enforces:
 * 1. Never claims material or finish identification based on camera appearance alone: if a
 *    material/finish is promised (e.g. "Granite countertop", "Stainless steel", "Teak wood"),
 *    it remains [PromiseStatus.REQUIRES_MANUAL_VERIFICATION] unless the user explicitly confirms
 *    physical/invoice verification (or an explicit mismatch/missing condition was already found).
 * 2. Brand specifications require readable OCR matching one of the promised brand tokens (or explicit
 *    user brand confirmation); an unreadable brand yields [PromiseStatus.REQUIRES_MANUAL_VERIFICATION],
 *    while a different readable brand yields [PromiseStatus.POSSIBLE_MISMATCH].
 * 3. Quantity shortfalls (e.g. 4 electrical points promised, 3 observed) yield
 *    [PromiseStatus.POSSIBLE_MISMATCH]; 0 observed yields [PromiseStatus.MISSING].
 */
object PromiseComparator {
    private val KNOWN_BRANDS = listOf(
        "jaquar", "hindware", "kohler", "cera", "parryware", "grohe", "roca",
        "kajaria", "somany", "nitco", "johnson", "orientbell",
        "havells", "legrand", "schneider", "anchor", "roma", "panasonic", "polycab", "finolex", "wipro",
        "crompton", "atomberg", "orient", "bajaj", "usha",
        "carysil", "nirali", "franke", "faber", "elica",
        "godrej", "dorset", "yale", "europa", "fenesta", "saint-gobain",
    )

    fun compare(req: PromiseRequirement, obs: PropertyObservation): ComparisonVerdict {
        // 1. Not yet checked
        if (obs.itemPresent == null && (obs.observedQuantity == null)) {
            return ComparisonVerdict(
                status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION,
                observedSummary = "Not yet inspected",
                explanation = "Inspect ${req.itemName} in ${req.roomName} to verify installation.",
            )
        }

        // 2. Missing item
        if (obs.itemPresent == false || (obs.observedQuantity != null && obs.observedQuantity <= 0)) {
            return ComparisonVerdict(
                status = PromiseStatus.MISSING,
                observedSummary = "0 observed (not installed)",
                explanation = "Promised ${formatPromised(req)}, but none observed in ${req.roomName}.",
            )
        }

        // 3. Quantity shortfall check
        val expQty = req.expectedQuantity
        val obsQty = obs.observedQuantity
        if (expQty != null && obsQty != null && obsQty < expQty) {
            return ComparisonVerdict(
                status = PromiseStatus.POSSIBLE_MISMATCH,
                observedSummary = "$obsQty observed (expected $expQty)",
                explanation = "Promised $expQty ${req.itemName}, but only $obsQty observed.",
            )
        }
        if (expQty != null && obsQty == null) {
            return ComparisonVerdict(
                status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION,
                observedSummary = "Present, count unconfirmed (expected $expQty)",
                explanation = "Confirm total installed count against promised quantity ($expQty).",
            )
        }

        // 4. Brand check (OCR + manual confirmation)
        val expBrand = req.expectedBrand?.trim()?.takeIf { it.isNotEmpty() }
        val combinedBrandText = listOfNotNull(obs.observedBrandOverride, obs.ocrText)
            .joinToString(" ")
            .lowercase(Locale.US)

        if (expBrand != null) {
            val promisedOptions = expBrand.lowercase(Locale.US)
                .split(Regex("[/,&]|\\bor\\b"))
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("branded") }

            val matchedPromised = promisedOptions.firstOrNull { opt ->
                combinedBrandText.contains(opt)
            }
            val detectedOtherBrand = KNOWN_BRANDS.firstOrNull { b ->
                b !in promisedOptions && Regex("\\b${Regex.escape(b)}\\b").containsMatchIn(combinedBrandText)
            }

            if (detectedOtherBrand != null && matchedPromised == null) {
                val cap = detectedOtherBrand.replaceFirstChar { it.uppercase() }
                return ComparisonVerdict(
                    status = PromiseStatus.POSSIBLE_MISMATCH,
                    observedSummary = "Visible brand '$cap' (promised $expBrand)",
                    explanation = "Visible label reads '$cap', which differs from promised '$expBrand'.",
                )
            }
            if (matchedPromised == null && !obs.userConfirmedBrand) {
                return ComparisonVerdict(
                    status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION,
                    observedSummary = "Brand unreadable",
                    explanation = "Promised '$expBrand'; brand marking unreadable from camera/OCR — manual verification required.",
                )
            }
        }

        // 5. Material / finish honesty rule: NEVER certify material from visual appearance alone
        val matOrFinish = listOfNotNull(req.expectedMaterial, req.expectedFinish).joinToString(", ").takeIf { it.isNotEmpty() }
        if (matOrFinish != null && !obs.userConfirmedMaterial) {
            val countPart = obsQty?.let { "$it present; " }.orEmpty()
            return ComparisonVerdict(
                status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION,
                observedSummary = "${countPart}material unverified ($matOrFinish)",
                explanation = "Camera cannot certify '$matOrFinish' from appearance alone. Verify invoice/grade stamp manually.",
            )
        }

        // 6. All applicable checks satisfied
        val summaryParts = buildList {
            if (obsQty != null) add("$obsQty detected/confirmed") else add("Present")
            if (expBrand != null) add("brand verified")
            if (matOrFinish != null && obs.userConfirmedMaterial) add("material confirmed by user")
        }
        return ComparisonVerdict(
            status = PromiseStatus.MATCHED,
            observedSummary = summaryParts.joinToString(", "),
            explanation = "Observed installation matches promised specification (${formatPromised(req)}).",
        )
    }

    fun formatPromised(req: PromiseRequirement): String = buildList {
        req.expectedQuantity?.let { add("${it}x") }
        req.expectedFinish?.let { add(it) }
        req.expectedMaterial?.let { add(it) }
        add(req.itemName)
        req.expectedDimension?.let { add("($it)") }
        req.expectedBrand?.let { add("[$it]") }
        req.installRequirement?.let { add("— $it") }
    }.joinToString(" ")
}
