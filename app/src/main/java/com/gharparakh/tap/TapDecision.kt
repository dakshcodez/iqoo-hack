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
)

/**
 * Decision rule from ARCHITECTURE.md 5.1: p >= 0.70 is Hollow, p <= 0.30 is Solid, anything else
 * is Uncertain. With several taps at one spot the median probability is used.
 */
object TapDecision {
    const val HOLLOW_AT = 0.70
    const val SOLID_AT = 0.30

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
        return decide(median(pHollows), pHollows.size)
    }

    fun median(xs: List<Double>): Double {
        val s = xs.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else 0.5 * (s[mid - 1] + s[mid])
    }
}

/**
 * Collects the last few taps at the current spot (default 3) so the UI can show a per-tap result
 * and the spot's median. Call [newSpot] when the user moves.
 */
class SpotAccumulator(private val maxTaps: Int = 3) {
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
