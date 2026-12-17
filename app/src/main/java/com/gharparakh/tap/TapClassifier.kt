package com.gharparakh.tap

import kotlin.math.exp
import kotlin.math.ln

/** Turns tap features into the probability that the spot is hollow. */
interface TapClassifier {
    /** Model id written into findings and report.json, e.g. "tap-rule-v1". */
    val modelName: String
    val modelVersion: String

    /** Probability in [0, 1] that the tapped spot is hollow. */
    fun pHollow(features: TapFeatures): Double
}

/**
 * Fallback classifier, built first (CLAUDE.md rule 4): hollow tiles tend to ring longer and lower
 * than bonded ones. Each cue is mapped to a log-odds term with a logistic ramp around a threshold.
 *
 * The default thresholds are a physical guess, not a calibration: UNVERIFIED until fitted on our
 * own recordings with ml/tap/calibrate_rule.py. Calibrated values replace them via [Params].
 */
class RuleClassifier(val params: Params = Params()) : TapClassifier {
    data class Params(
        /** Decay time (ms) at which this cue is neutral. */
        val decayMidMs: Double = 25.0,
        /** How many ms of decay change the log-odds by 1. */
        val decayScaleMs: Double = 8.0,
        /** Dominant frequency (Hz) at which this cue is neutral; lower means more hollow. */
        val dominantMidHz: Double = 1_500.0,
        /** Width of the frequency ramp in octaves per unit of log-odds. */
        val dominantScaleOctaves: Double = 0.75,
        /** Weight of the frequency cue relative to the decay cue. */
        val dominantWeight: Double = 0.5,
        val calibrated: Boolean = false,
    ) {
        companion object {
            /** Reads the tap-rule.txt that ml/tap/train.py writes ("key value" lines, # comments). */
            fun parse(text: String): Params {
                var p = Params()
                text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { line ->
                    val (key, value) = line.split(Regex("\\s+"), limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    p = when (key) {
                        "decay_mid_ms" -> p.copy(decayMidMs = value.toDouble())
                        "decay_scale_ms" -> p.copy(decayScaleMs = value.toDouble())
                        "dominant_mid_hz" -> p.copy(dominantMidHz = value.toDouble())
                        "dominant_scale_octaves" -> p.copy(dominantScaleOctaves = value.toDouble())
                        "dominant_weight" -> p.copy(dominantWeight = value.toDouble())
                        "calibrated" -> p.copy(calibrated = value.toBoolean())
                        else -> throw IllegalArgumentException("unknown key in tap rule: $key")
                    }
                }
                return p
            }
        }
    }

    override val modelName = "tap-rule"
    override val modelVersion = if (params.calibrated) "1" else "1-uncalibrated"

    override fun pHollow(features: TapFeatures): Double {
        val decayTerm = (features.decayMs - params.decayMidMs) / params.decayScaleMs
        val dominant = features.dominantHz.coerceAtLeast(1.0)
        val octavesBelow = ln(params.dominantMidHz / dominant) / ln(2.0)
        val freqTerm = params.dominantWeight * octavesBelow / params.dominantScaleOctaves
        val p = sigmoid(decayTerm + freqTerm)
        // Uncalibrated guesses must not claim near-certainty: the logistic ramp saturates to 0 or 1
        // on loud taps without any evidence that the thresholds fit real tiles.
        return if (params.calibrated) p else p.coerceIn(UNCALIBRATED_MIN, UNCALIBRATED_MAX)
    }

    companion object {
        const val UNCALIBRATED_MIN = 0.2
        const val UNCALIBRATED_MAX = 0.8
    }
}

/**
 * Logistic regression trained in ml/tap/train.py on standardised [TapFeatures].
 * The model file is plain text so it can be read without any JSON library and diffed in git:
 *
 * ```
 * # comments
 * model tap-logreg
 * version 3
 * features tapfeat-v1
 * bias -0.42
 * feature decay_ms 24.1 9.7 1.83      (name, mean, std, weight)
 * ```
 * Features not listed get weight 0.
 */
class LogisticTapClassifier(
    override val modelName: String,
    override val modelVersion: String,
    private val bias: Double,
    private val terms: List<Term>,
) : TapClassifier {
    data class Term(val index: Int, val mean: Double, val std: Double, val weight: Double)

    override fun pHollow(features: TapFeatures): Double {
        var z = bias
        for (t in terms) {
            val x = (features.values[t.index] - t.mean) / (if (t.std > 0) t.std else 1.0)
            z += t.weight * x
        }
        return sigmoid(z)
    }

    companion object {
        fun parse(text: String): LogisticTapClassifier {
            var name = "tap-logreg"
            var version = "0"
            var featureVersion: String? = null
            var bias = 0.0
            val terms = mutableListOf<Term>()
            text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { line ->
                val parts = line.split(Regex("\\s+"))
                when (parts[0]) {
                    "model" -> name = parts[1]
                    "version" -> version = parts[1]
                    "features" -> featureVersion = parts[1]
                    "bias" -> bias = parts[1].toDouble()
                    "feature" -> {
                        require(parts.size == 5) { "bad feature line: $line" }
                        terms += Term(TapFeatures.index(parts[1]), parts[2].toDouble(), parts[3].toDouble(), parts[4].toDouble())
                    }
                    else -> throw IllegalArgumentException("unknown key in tap model: ${parts[0]}")
                }
            }
            require(featureVersion == TapFeatures.VERSION) {
                "model was trained on features $featureVersion but the app computes ${TapFeatures.VERSION}"
            }
            return LogisticTapClassifier(name, version, bias, terms)
        }
    }
}

internal fun sigmoid(z: Double): Double = 1.0 / (1.0 + exp(-z))
