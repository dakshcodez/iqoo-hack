package com.gharparakh.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TapClassifierTest {
    private val sr = 48_000
    private val extractor = TapFeatureExtractor(sr)

    @Test
    fun ruleSeparatesSyntheticRingingFromSyntheticThud() {
        // Sanity check of the rule's direction only (long + low = hollow). Not an accuracy claim.
        val rule = RuleClassifier()
        val thud = extractor.extract(Synth.tap(sr, 3500.0, 3.0, lengthMs = 200.0))
        val ring = extractor.extract(Synth.tap(sr, 700.0, 40.0, lengthMs = 200.0))
        assertTrue(rule.pHollow(thud) < TapDecision.SOLID_AT)
        assertTrue(rule.pHollow(ring) > TapDecision.HOLLOW_AT)
        assertEquals("1-uncalibrated", rule.modelVersion)
    }

    @Test
    fun uncalibratedRuleNeverClaimsCertainty() {
        val ring = extractor.extract(Synth.tap(sr, 300.0, 120.0, lengthMs = 400.0))
        val thud = extractor.extract(Synth.tap(sr, 6000.0, 1.0, lengthMs = 200.0))
        assertEquals(RuleClassifier.UNCALIBRATED_MAX, RuleClassifier().pHollow(ring), 1e-12)
        assertEquals(RuleClassifier.UNCALIBRATED_MIN, RuleClassifier().pHollow(thud), 1e-12)
        val calibrated = RuleClassifier(RuleClassifier.Params(calibrated = true))
        assertTrue(calibrated.pHollow(ring) > RuleClassifier.UNCALIBRATED_MAX)
    }

    @Test
    fun logisticModelParsesAndScores() {
        val model = LogisticTapClassifier.parse(
            """
            # test model
            model tap-logreg
            version 7
            features ${TapFeatures.VERSION}
            bias 0.5
            feature decay_ms 20.0 10.0 2.0
            """.trimIndent()
        )
        assertEquals("7", model.modelVersion)
        val v = DoubleArray(TapFeatures.NAMES.size)
        v[TapFeatures.index("decay_ms")] = 20.0
        assertEquals(sigmoid(0.5), model.pHollow(TapFeatures(v)), 1e-12)
        v[TapFeatures.index("decay_ms")] = 30.0
        assertEquals(sigmoid(2.5), model.pHollow(TapFeatures(v)), 1e-12)
    }

    @Test
    fun logisticModelRejectsOtherFeatureVersions() {
        assertThrows(IllegalArgumentException::class.java) {
            LogisticTapClassifier.parse("features tapfeat-v0\nbias 0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LogisticTapClassifier.parse("features ${TapFeatures.VERSION}\nfeature not_a_feature 0 1 1")
        }
    }

    @Test
    fun decisionThresholds() {
        assertEquals(TapVerdict.HOLLOW, TapDecision.decide(0.70).verdict)
        assertEquals(TapVerdict.SOLID, TapDecision.decide(0.30).verdict)
        assertEquals(TapVerdict.UNCERTAIN, TapDecision.decide(0.5).verdict)
        assertEquals(0.9, TapDecision.decide(0.1).confidence, 1e-12)
    }

    @Test
    fun spotUsesMedianOfLastThree() {
        val spot = SpotAccumulator(3)
        spot.add(0.9)
        spot.add(0.1)
        val r = spot.add(0.8)
        assertEquals(0.8, r.pHollow, 1e-12)
        assertEquals(3, r.tapCount)
        assertTrue("2 hollow and 1 solid of 3 disagree", r.inconsistent)
        assertEquals(TapVerdict.UNCERTAIN, r.verdict)
        val r2 = spot.add(0.2) // window is now 0.1, 0.8, 0.2
        assertEquals(0.2, r2.pHollow, 1e-12)
        spot.newSpot()
        assertEquals(0, spot.count)
    }

    @Test
    fun spotDisagreementNeedsBothSidesAndNoClearMajority() {
        assertTrue(!TapDecision.disagree(listOf(0.9, 0.8, 0.75)))
        assertTrue("uncertain taps are not a disagreement", !TapDecision.disagree(listOf(0.9, 0.5, 0.45)))
        assertTrue(TapDecision.disagree(listOf(0.9, 0.1)))
        assertTrue(TapDecision.disagree(listOf(0.9, 0.85, 0.1)))
        assertTrue("one outlier in four is outvoted", !TapDecision.disagree(listOf(0.9, 0.85, 0.8, 0.1)))
        assertTrue(TapDecision.disagree(listOf(0.9, 0.85, 0.8, 0.1, 0.2)))

        val one = TapDecision.decideSpot(listOf(0.9, 0.85, 0.8, 0.1))
        assertEquals(TapVerdict.HOLLOW, one.verdict)
        assertTrue(!one.inconsistent)
        val split = TapDecision.decideSpot(listOf(0.9, 0.2, 0.1, 0.85))
        assertEquals(TapVerdict.UNCERTAIN, split.verdict)
        assertTrue(split.inconsistent)
        assertEquals(4, split.tapCount)
    }

    @Test
    fun consistentTapsClearADisagreement() {
        val spot = SpotAccumulator()
        spot.add(0.1)
        assertTrue(spot.add(0.9).inconsistent)
        spot.add(0.1)
        spot.add(0.15)
        val r = spot.add(0.2) // 0.1, 0.9, 0.1, 0.15, 0.2: one hollow in five
        assertTrue(!r.inconsistent)
        assertEquals(TapVerdict.SOLID, r.verdict)
        assertEquals(5, r.tapCount)
    }

    @Test
    fun fittedRuleFileFromTrainPyDropsTheUncalibratedCap() {
        // Same layout as the tap-rule.txt that ml/tap/train.py writes (numbers are only a fixture).
        val text = """
            # calibrated on 121 taps
            calibrated true
            decay_mid_ms 27.7
            decay_scale_ms 1.83
            dominant_mid_hz 1500
            dominant_scale_octaves 1
            dominant_weight 0.4
        """.trimIndent()
        val rule = RuleClassifier(RuleClassifier.Params.parse(text))
        assertTrue(rule.params.calibrated)
        assertEquals("1", rule.modelVersion)
        val ring = extractor.extract(Synth.tap(sr, 300.0, 120.0, lengthMs = 400.0))
        val thud = extractor.extract(Synth.tap(sr, 6000.0, 1.0, lengthMs = 200.0))
        assertTrue(rule.pHollow(ring) > RuleClassifier.UNCALIBRATED_MAX)
        assertTrue(rule.pHollow(thud) < RuleClassifier.UNCALIBRATED_MIN)
    }
}
