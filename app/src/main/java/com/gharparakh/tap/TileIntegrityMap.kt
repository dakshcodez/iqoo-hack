package com.gharparakh.tap

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** Screening outcome for one tile in the Acoustic Tile Integrity Map (Phase 3.3). */
enum class TileScreeningVerdict {
    UNTESTED,
    /** Green: acoustic signature is consistent with the room's solid baseline. */
    SOLID_BASELINE,
    /** Yellow: ambiguous score or conflicting taps across the 3-tap sequence. */
    UNCERTAIN,
    /** Red: hollow-like acoustic anomaly (screening indicator, never a definitive structural diagnosis). */
    ACOUSTIC_ANOMALY,
}

@Serializable
data class TileTapHistoryEntry(
    val sampleNumber: Int,
    val timestampMs: Long,
    val anomalyScore: Double,
    val decayMs: Double,
    val dominantHz: Double,
    val attackCentroidHz: Double,
    val bandwidthHz: Double,
    val latencyMs: Double,
)

@Serializable
data class TileFeatureSnapshot(
    val version: String,
    val values: List<Double>,
) {
    fun toFeatures(): TapFeatures? =
        if (version == TapFeatures.VERSION && values.size == TapFeatures.NAMES.size) {
            TapFeatures(values.toDoubleArray())
        } else {
            null
        }

    companion object {
        fun from(features: TapFeatures) = TileFeatureSnapshot(TapFeatures.VERSION, features.values.toList())
    }
}

/** Room-level acoustic baseline built from 1 or more reference solid tiles in the same room. */
data class RoomBaselineProfile(
    val tileCount: Int,
    val decayMs: Double,
    val dominantHz: Double,
    val attackCentroidHz: Double,
    val attackLowDb: Double,
    val peakQ: Double,
    val flatnessDb: Double,
) {
    companion object {
        fun fromBaselineFeatures(baselines: List<TapFeatures>): RoomBaselineProfile? {
            if (baselines.isEmpty()) return null
            return RoomBaselineProfile(
                tileCount = baselines.size,
                decayMs = TapDecision.median(baselines.map { it.decayMs }),
                dominantHz = TapDecision.median(baselines.map { it.dominantHz.coerceAtLeast(50.0) }),
                attackCentroidHz = TapDecision.median(baselines.map { it.attackCentroidHz.coerceAtLeast(50.0) }),
                attackLowDb = TapDecision.median(baselines.map { it.attackLowDb }),
                peakQ = TapDecision.median(baselines.map { it.peakQ }),
                flatnessDb = TapDecision.median(baselines.map { it.flatnessDb }),
            )
        }
    }
}

/**
 * Evaluates a tile impact against both [TapClassifier] and an optional [RoomBaselineProfile].
 *
 * When no learned model is present, baseline comparison anchors screening to the room's actual tile
 * size, mortar thickness, and reverberation without inventing unverified ML performance claims.
 */
object BaselineAnomalyScreener {
    const val ANOMALY_AT = 0.70
    const val SOLID_AT = 0.30
    private const val UNCERTAIN_LOW = SOLID_AT + 0.01
    private const val UNCERTAIN_HIGH = ANOMALY_AT - 0.01

    data class Evaluation(
        val anomalyScore: Double,
        val mode: String,
    )

    /** Directional hollow-flexure divergence relative to [baseline], mapped to [0.05, 0.95]. */
    fun baselineDivergenceScore(features: TapFeatures, baseline: RoomBaselineProfile): Double {
        val dDecay = (features.decayMs - baseline.decayMs) / 7.5
        val dDomOct = ln(baseline.dominantHz / features.dominantHz.coerceAtLeast(50.0)) / ln(2.0) / 0.65
        val dAtkCentOct = ln(baseline.attackCentroidHz / features.attackCentroidHz.coerceAtLeast(50.0)) / ln(2.0) / 0.75
        val dAtkLow = (features.attackLowDb - baseline.attackLowDb) / 5.0
        val dPeakQ = ((features.peakQ - baseline.peakQ) / 8.0).coerceIn(-1.0, 1.5)
        val dTonal = ((baseline.flatnessDb - features.flatnessDb) / 6.0).coerceIn(-1.0, 1.5)

        // Centered slightly negative (-0.9) so a tile matching the solid baseline (all deltas ~ 0)
        // scores ~0.29 (SOLID_BASELINE), while hollow-direction shifts push >= 0.70 (ACOUSTIC_ANOMALY).
        val z = -0.95 +
            0.40 * dDecay +
            0.22 * dDomOct +
            0.16 * dAtkCentOct +
            0.12 * dAtkLow +
            0.05 * dPeakQ +
            0.05 * dTonal
        return (1.0 / (1.0 + exp(-1.6 * z))).coerceIn(0.05, 0.95)
    }

    fun evaluate(
        features: TapFeatures,
        classifier: TapClassifier,
        baseline: RoomBaselineProfile?,
    ): Evaluation {
        val modelP = classifier.pHollow(features)
        val isUncalibratedRule = classifier is RuleClassifier && !classifier.params.calibrated
        if (baseline == null) {
            // An uncalibrated rule with no reference tile has nothing to compare against, so it may
            // not call a tile solid or anomalous: its score is held inside the uncertain band.
            return Evaluation(
                anomalyScore = if (isUncalibratedRule) modelP.coerceIn(UNCERTAIN_LOW, UNCERTAIN_HIGH) else modelP,
                mode = if (isUncalibratedRule) "uncalibrated-physics-screening" else "${classifier.modelName}/${classifier.modelVersion}",
            )
        }
        val baseP = baselineDivergenceScore(features, baseline)
        val fused = if (isUncalibratedRule) {
            0.75 * baseP + 0.25 * modelP
        } else {
            0.65 * modelP + 0.35 * baseP
        }
        val mode = if (isUncalibratedRule) {
            "baseline-comparison (${baseline.tileCount} ref)"
        } else {
            "${classifier.modelName}+baseline (${baseline.tileCount} ref)"
        }
        return Evaluation(fused.coerceIn(0.02, 0.98), mode)
    }
}

/**
 * Three-tap per-tile aggregator (Phase 3.3): collects up to [targetSamples] valid impacts on one
 * numbered tile, computes median anomaly score, detects inter-tap disagreement, and produces the
 * screening verdict + confidence + median feature vector.
 */
class ThreeTapTileAggregator(val targetSamples: Int = 3) {
    private val entries = mutableListOf<TileTapHistoryEntry>()
    private val featureList = mutableListOf<TapFeatures>()

    val count: Int get() = entries.size
    val isComplete: Boolean get() = entries.size >= targetSamples
    val history: List<TileTapHistoryEntry> get() = entries.toList()

    fun clear() {
        entries.clear()
        featureList.clear()
    }

    data class TileAggregationResult(
        val verdict: TileScreeningVerdict,
        val anomalyScore: Double,
        val confidence: Double,
        val sampleCount: Int,
        val inconsistent: Boolean,
        val medianFeatures: TapFeatures,
        val history: List<TileTapHistoryEntry>,
    )

    fun addTap(
        features: TapFeatures,
        anomalyScore: Double,
        latencyMs: Double,
        timestampMs: Long = System.currentTimeMillis(),
    ): TileAggregationResult {
        if (entries.size >= targetSamples) {
            entries.removeAt(0)
            featureList.removeAt(0)
        }
        featureList += features
        entries += TileTapHistoryEntry(
            sampleNumber = entries.size + 1,
            timestampMs = timestampMs,
            anomalyScore = anomalyScore,
            decayMs = features.decayMs,
            dominantHz = features.dominantHz,
            attackCentroidHz = features.attackCentroidHz,
            bandwidthHz = features.bandwidthHz,
            latencyMs = latencyMs,
        )
        val scores = entries.map { it.anomalyScore }
        val medScore = TapDecision.median(scores)
        val inconsistent = scores.size >= 2 && TapDecision.disagree(scores)
        val verdict = when {
            inconsistent -> TileScreeningVerdict.UNCERTAIN
            medScore >= BaselineAnomalyScreener.ANOMALY_AT -> TileScreeningVerdict.ACOUSTIC_ANOMALY
            medScore <= BaselineAnomalyScreener.SOLID_AT -> TileScreeningVerdict.SOLID_BASELINE
            else -> TileScreeningVerdict.UNCERTAIN
        }
        val confidence = when (verdict) {
            TileScreeningVerdict.ACOUSTIC_ANOMALY -> medScore
            TileScreeningVerdict.SOLID_BASELINE -> 1.0 - medScore
            // No call was made, so there is no confidence to show (a score near 0.5 used to read as 100%).
            TileScreeningVerdict.UNCERTAIN -> 0.0
            TileScreeningVerdict.UNTESTED -> 0.0
        }.coerceIn(0.0, 1.0)
        val medFeat = DoubleArray(TapFeatures.NAMES.size) { idx ->
            TapDecision.median(featureList.map { it.values[idx] })
        }
        return TileAggregationResult(
            verdict = verdict,
            anomalyScore = medScore,
            confidence = confidence,
            sampleCount = entries.size,
            inconsistent = inconsistent,
            medianFeatures = TapFeatures(medFeat),
            history = entries.toList(),
        )
    }
}

/** Room-level metrics for a Tile Integrity Map. */
data class RoomTileSummary(
    val totalTiles: Int,
    val testedTiles: Int,
    val solidCount: Int,
    val uncertainCount: Int,
    val anomalyCount: Int,
    val baselineCount: Int,
) {
    /** Share of tested tiles exhibiting hollow-like acoustic anomaly, 0..100%. */
    val anomalyPercent: Double
        get() = if (testedTiles == 0) 0.0 else (anomalyCount * 100.0) / testedTiles

    val completionPercent: Int
        get() = if (totalTiles == 0) 0 else ((testedTiles * 100.0) / totalTiles).roundToInt()
}

object TileMapCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeHistory(entries: List<TileTapHistoryEntry>): String = json.encodeToString(entries)

    fun decodeHistory(raw: String): List<TileTapHistoryEntry> =
        runCatching { json.decodeFromString<List<TileTapHistoryEntry>>(raw) }.getOrDefault(emptyList())

    fun encodeFeatures(features: TapFeatures): String = json.encodeToString(TileFeatureSnapshot.from(features))

    fun decodeFeatures(raw: String?): TapFeatures? =
        raw?.let { runCatching { json.decodeFromString<TileFeatureSnapshot>(it).toFeatures() }.getOrNull() }
}
