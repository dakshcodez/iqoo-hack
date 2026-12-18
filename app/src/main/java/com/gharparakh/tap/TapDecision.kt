package com.gharparakh.tap

enum class TapVerdict { SOLID, HOLLOW, UNCERTAIN }

/** The result shown to the user for one tap or one spot. */
data class TapResult(
    val verdict: TapVerdict,
    /** Probability of hollow from the classifier (or the median over the spot's taps). */
    val pHollow: Double,
    /** Confidence in the shown verdict: pHollow for HOLLOW, 1 - pHollow for SOLID, max of both otherwise. */
    val confidence: Double,
    /** How many taps went into this result. */
    val tapCount: Int,
    /**
     * The spot's taps disagree: some sound hollow and some solid (see [TapDecision.disagree]).
     * The verdict is then Uncertain whatever the median says, and the user is asked to tap again.
     */
    val inconsistent: Boolean = false,
)

/**
 * Decision rule from ARCHITECTURE.md 5.1: p >= 0.70 is Hollow, p <= 0.30 is Solid, anything else
 * is Uncertain. With several taps at one spot the median probability is used, unless the taps
 * disagree, which makes the spot Uncertain.
 */
object TapDecision {
    const val HOLLOW_AT = 0.70
    const val SOLID_AT = 0.30

    /**
     * Taps at one spot disagree when some are on the hollow side (p >= [HOLLOW_AT]) and some on the
     * solid side (p <= [SOLID_AT]), and the smaller side is more than this share of them. So 1 of
     * 3 disagrees, 1 of 4 or 5 is an outlier the median absorbs. One tile can hold a void under
     * part of it, a tap can land on a grout line, and a stray sound can pass the gates: a median
     * alone would hide all three. 0.25 is UNVERIFIED on recorded taps.
     */
    const val DISAGREE_SHARE = 0.25

    fun decide(pHollow: Double, tapCount: Int = 1): TapResult {
        val p = pHollow.coerceIn(0.0, 1.0)
        val verdict = when {
            p >= HOLLOW_AT -> TapVerdict.HOLLOW
            p <= SOLID_AT -> TapVerdict.SOLID
            else -> TapVerdict.UNCERTAIN
        }
        val confidence = when (verdict) {
            TapVerdict.HOLLOW -> p
            TapVerdict.SOLID -> 1 - p
            TapVerdict.UNCERTAIN -> maxOf(p, 1 - p)
        }
        return TapResult(verdict, p, confidence, tapCount)
    }

    /** A tap whose features cannot be trusted (for example clipped): Uncertain, whatever [pHollow] is. */
    fun uncertain(pHollow: Double): TapResult {
        val p = pHollow.coerceIn(0.0, 1.0)
        return TapResult(TapVerdict.UNCERTAIN, p, maxOf(p, 1 - p), 1)
    }

    fun decideSpot(pHollows: List<Double>): TapResult {
        require(pHollows.isNotEmpty())
        val p = median(pHollows)
        if (disagree(pHollows)) return uncertain(p).copy(tapCount = pHollows.size, inconsistent = true)
        return decide(p, pHollows.size)
    }

    /** True if the taps fall on both sides of the decision with no clear majority ([DISAGREE_SHARE]). */
    fun disagree(pHollows: List<Double>): Boolean {
        val hollow = pHollows.count { it >= HOLLOW_AT }
        val solid = pHollows.count { it <= SOLID_AT }
        val minority = minOf(hollow, solid)
        return minority > 0 && minority.toDouble() / (hollow + solid) > DISAGREE_SHARE
    }

    fun median(xs: List<Double>): Double {
        val s = xs.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else 0.5 * (s[mid - 1] + s[mid])
    }
}

/**
 * Collects the last few taps at the current spot (default 5) so the UI can show a per-tap result
 * and the spot's median. Call [newSpot] when the user moves. Five rather than three, so one odd
 * tap is outvoted (see [TapDecision.DISAGREE_SHARE]) instead of flagging the spot until it falls
 * out of the window; after a disagreement, a few consistent taps push the odd ones out.
 */
class SpotAccumulator(private val maxTaps: Int = DEFAULT_TAPS) {
    companion object {
        const val DEFAULT_TAPS = 5
    }

    private val ps = ArrayDeque<Double>()

    fun add(pHollow: Double): TapResult {
        ps.addLast(pHollow)
        while (ps.size > maxTaps) ps.removeFirst()
        return TapDecision.decideSpot(ps.toList())
    }

    /** The spot's result so far, or null before its first tap. */
    fun current(): TapResult? = if (ps.isEmpty()) null else TapDecision.decideSpot(ps.toList())

    fun newSpot() = ps.clear()
    val count: Int get() = ps.size
}
