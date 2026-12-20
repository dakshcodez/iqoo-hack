package com.gharparakh.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TileIntegrityMapTest {
    private val sr = 48_000
    private val extractor = TapFeatureExtractor(sr)

    @Test
    fun baselineComparisonScoresMatchingSolidLowAndHollowShiftHigh() {
        val solidRef1 = extractor.extract(Synth.tap(sr, 3200.0, 4.0, lengthMs = 200.0))
        val solidRef2 = extractor.extract(Synth.tap(sr, 3000.0, 4.5, lengthMs = 200.0))
        val baseline = RoomBaselineProfile.fromBaselineFeatures(listOf(solidRef1, solidRef2))
        assertNotNull(baseline)

        val rule = RuleClassifier()
        val anotherSolid = extractor.extract(Synth.tap(sr, 3100.0, 4.2, lengthMs = 200.0))
        val hollowLike = extractor.extract(Synth.tap(sr, 650.0, 42.0, lengthMs = 200.0))

        val solidEval = BaselineAnomalyScreener.evaluate(anotherSolid, rule, baseline)
        val hollowEval = BaselineAnomalyScreener.evaluate(hollowLike, rule, baseline)

        assertTrue("solid=${solidEval.anomalyScore}", solidEval.anomalyScore <= BaselineAnomalyScreener.SOLID_AT)
        assertTrue("hollow=${hollowEval.anomalyScore}", hollowEval.anomalyScore >= BaselineAnomalyScreener.ANOMALY_AT)
        assertTrue(solidEval.mode.contains("baseline"))
    }

    @Test
    fun withoutAReferenceTileTheUncalibratedRuleCanOnlySayUncertain() {
        val rule = RuleClassifier()
        val hollowLike = extractor.extract(Synth.tap(sr, 650.0, 42.0, lengthMs = 200.0))
        val solidLike = extractor.extract(Synth.tap(sr, 3100.0, 4.2, lengthMs = 200.0))
        for (f in listOf(hollowLike, solidLike)) {
            val eval = BaselineAnomalyScreener.evaluate(f, rule, null)
            assertTrue("score=${eval.anomalyScore}", eval.anomalyScore > BaselineAnomalyScreener.SOLID_AT)
            assertTrue("score=${eval.anomalyScore}", eval.anomalyScore < BaselineAnomalyScreener.ANOMALY_AT)
        }
        // Three such taps make an uncertain tile, never a red or green one.
        val agg = ThreeTapTileAggregator(3)
        var last = agg.addTap(hollowLike, BaselineAnomalyScreener.evaluate(hollowLike, rule, null).anomalyScore, 200.0, 1L)
        repeat(2) { last = agg.addTap(hollowLike, BaselineAnomalyScreener.evaluate(hollowLike, rule, null).anomalyScore, 200.0, 2L + it) }
        assertEquals(TileScreeningVerdict.UNCERTAIN, last.verdict)
        assertEquals("an uncertain tile carries no confidence", 0.0, last.confidence, 0.0)
    }

    @Test
    fun threeTapAggregatorReducesOutlierAndFlagsDisagreement() {
        val feat = extractor.extract(Synth.tap(sr, 900.0, 35.0, lengthMs = 200.0))
        val agg = ThreeTapTileAggregator(3)

        val r1 = agg.addTap(feat, 0.82, 240.0, 1000L)
        assertEquals(1, r1.sampleCount)
        assertEquals(TileScreeningVerdict.ACOUSTIC_ANOMALY, r1.verdict)

        // Conflicting second tap -> disagreement -> UNCERTAIN
        val r2 = agg.addTap(feat, 0.14, 235.0, 2000L)
        assertEquals(2, r2.sampleCount)
        assertTrue(r2.inconsistent)
        assertEquals(TileScreeningVerdict.UNCERTAIN, r2.verdict)

        // 2 hollow vs 1 solid in 3 taps still triggers disagreement safety (minority 1/3 > 0.25)
        val r3 = agg.addTap(feat, 0.85, 230.0, 3000L)
        assertEquals(3, r3.sampleCount)
        assertTrue(r3.inconsistent)
        assertEquals(TileScreeningVerdict.UNCERTAIN, r3.verdict)

        // Consistent retest clears disagreement
        agg.clear()
        agg.addTap(feat, 0.81, 220.0)
        agg.addTap(feat, 0.78, 225.0)
        val clean = agg.addTap(feat, 0.84, 218.0)
        assertFalse(clean.inconsistent)
        assertEquals(TileScreeningVerdict.ACOUSTIC_ANOMALY, clean.verdict)
        assertEquals(0.81, clean.anomalyScore, 1e-9)
    }

    @Test
    fun roomTileSummaryComputesAnomalyAndCompletionPercentages() {
        val summary = RoomTileSummary(
            totalTiles = 16,
            testedTiles = 12,
            solidCount = 9,
            uncertainCount = 1,
            anomalyCount = 2,
            baselineCount = 2,
        )
        assertEquals(75, summary.completionPercent)
        assertEquals(16.666, summary.anomalyPercent, 0.01)
    }

    @Test
    fun codecRoundTripsHistoryAndFeatures() {
        val feat = extractor.extract(Synth.tap(sr, 1400.0, 14.0, lengthMs = 200.0))
        val encodedFeat = TileMapCodec.encodeFeatures(feat)
        val decodedFeat = TileMapCodec.decodeFeatures(encodedFeat)
        assertNotNull(decodedFeat)
        for (i in TapFeatures.NAMES.indices) {
            assertEquals(feat.values[i], decodedFeat!!.values[i], 1e-9)
        }

        val hist = listOf(TileTapHistoryEntry(1, 1234L, 0.76, 31.2, 820.0, 790.0, 410.0, 228.0))
        val decodedHist = TileMapCodec.decodeHistory(TileMapCodec.encodeHistory(hist))
        assertEquals(hist, decodedHist)
    }

    @Test
    fun treeEnsembleAndMlpClassifiersParseAndScore() {
        val treeText = """
            kind forest
            model tap-rf
            version 20261220
            features ${TapFeatures.VERSION}
            base_score 0.0
            tree 0.5
            node 0 split decay_ms 20.0 1 2
            node 1 leaf 0.1
            node 2 leaf 0.9
            tree 0.5
            node 0 split dominant_hz 1200.0 1 2
            node 1 leaf 0.8
            node 2 leaf 0.2
        """.trimIndent()
        val rf = TreeEnsembleTapClassifier.parse(treeText)
        val lowDecayHighFreq = DoubleArray(TapFeatures.NAMES.size).also {
            it[TapFeatures.index("decay_ms")] = 8.0
            it[TapFeatures.index("dominant_hz")] = 2500.0
        }
        val highDecayLowFreq = DoubleArray(TapFeatures.NAMES.size).also {
            it[TapFeatures.index("decay_ms")] = 38.0
            it[TapFeatures.index("dominant_hz")] = 700.0
        }
        assertEquals(0.15, rf.pHollow(TapFeatures(lowDecayHighFreq)), 1e-9)
        assertEquals(0.85, rf.pHollow(TapFeatures(highDecayLowFreq)), 1e-9)

        val mlpText = """
            model tap-mlp
            version 20261220
            features ${TapFeatures.VERSION}
            input decay_ms 20.0 10.0
            input dominant_hz 1500.0 500.0
            hidden 0.0 1.5 -1.0
            hidden -0.5 -1.0 1.0
            output -0.2 2.0 -1.5
        """.trimIndent()
        val mlp = MlpTapClassifier.parse(mlpText)
        assertTrue(mlp.pHollow(TapFeatures(highDecayLowFreq)) > mlp.pHollow(TapFeatures(lowDecayHighFreq)))

        assertThrows(IllegalArgumentException::class.java) {
            TreeEnsembleTapClassifier.parse(treeText.replace(TapFeatures.VERSION, "tapfeat-v1"))
        }
    }
}
