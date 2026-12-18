package com.gharparakh.tap

/** Everything known about one detected tap, from audio to verdict. */
class TapEvent(
    val window: TapWindow,
    val features: TapFeatures,
    /** Result for this tap alone. */
    val tap: TapResult,
    /** Median result over the recent taps at the current spot. */
    val spot: TapResult,
    val modelName: String,
    val modelVersion: String,
    /** Time from the end of the tap window arriving to the result, in ms (feature + classify). */
    val processingMs: Double,
    /**
     * The microphone clipped during this tap. Its features are distorted (decay stretched, centroid
     * raised), so [tap] is Uncertain whatever the classifier says, and it is left out of [spot].
     */
    val clipped: Boolean = false,
    /**
     * The sound rose too slowly to be a knock (see [TapKnockGate]): most likely handling noise,
     * fingers or a palm moving on the phone. Treated like [clipped]: Uncertain, left out of [spot].
     */
    val notKnock: Boolean = false,
)

/** Detects taps loud enough to hit the top of the microphone's range. */
object TapClipping {
    /** |sample| at or above this counts as clipped. PCM16 full scale is 32767 / 32768. */
    const val LEVEL = 0.99f
    /** One sample at full scale can be a genuine peak; this many cannot. */
    const val MIN_SAMPLES = 3

    fun isClipped(samples: FloatArray): Boolean {
        var n = 0
        for (s in samples) if (s >= LEVEL || s <= -LEVEL) { if (++n >= MIN_SAMPLES) return true }
        return false
    }
}

/**
 * Rejects sounds that are not knocks. A coin or mallet on a tile is an impact: the sound peaks
 * within a few ms of the onset. Handling noise (fingers shifting on the phone, a palm brushing the
 * mic) swells over tens of ms, and its low rumble with a slow fall otherwise reads as a long, low
 * ring, which the rule calls hollow. The gate measures the rise time: on a 2 ms energy envelope
 * (the same hops the decay feature uses), the time from the onset to the first hop with at least
 * half the peak hop's energy. Half, not the peak itself: a long ring is nearly flat over its first
 * hops, so where its exact peak falls depends on phase (up to 8 ms on synthetic rings), while it
 * always reaches half power at once.
 *
 * [MAX_RISE_MS] is UNVERIFIED: chosen on synthetic signals (damped sines of 100 Hz to 4 kHz and
 * 2 to 300 ms reach half power within 2 ms; swelling low rumble takes 6 to 46 ms, median 16), not
 * on recorded taps. A sharp thump on the phone body still passes. Mirrored in ml/tap/onset.py
 * (is_knock), so training data is filtered the same way.
 */
object TapKnockGate {
    const val MAX_RISE_MS = 6.0
    const val HOP_MS = 2.0

    /** ms from the onset to the first 2 ms hop of [postOnset] with at least half the peak hop energy. */
    fun riseMs(postOnset: FloatArray, sampleRate: Int): Double {
        val hop = maxOf(1, Math.round(sampleRate * HOP_MS / 1000.0).toInt())
        val hops = postOnset.size / hop
        val env = DoubleArray(hops) { h ->
            var e = 0.0
            for (i in h * hop until (h + 1) * hop) e += postOnset[i].toDouble() * postOnset[i]
            e
        }
        val peak = env.maxOrNull() ?: return 0.0
        val first = env.indexOfFirst { it >= 0.5 * peak }
        return first * hop * 1000.0 / sampleRate
    }

    fun isKnock(postOnset: FloatArray, sampleRate: Int): Boolean = riseMs(postOnset, sampleRate) <= MAX_RISE_MS
}

/**
 * The pure-Kotlin TapSound pipeline: audio blocks in, [TapEvent]s out. Android-specific capture,
 * haptics and UI wrap around this; everything in here runs in JVM tests on recorded WAVs.
 * Not thread-safe: call from one thread (the tap dispatcher).
 */
class TapPipeline(
    var classifier: TapClassifier,
    onsetConfig: OnsetConfig = OnsetConfig(),
    tapsPerSpot: Int = SpotAccumulator.DEFAULT_TAPS,
) {
    val segmenter = TapSegmenter(onsetConfig)
    private val extractor = TapFeatureExtractor(onsetConfig.sampleRate)
    private val spot = SpotAccumulator(tapsPerSpot)

    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<TapEvent> {
        val windows = segmenter.process(samples, offset, length)
        if (windows.isEmpty()) return emptyList()
        return windows.map { w ->
            val t0 = System.nanoTime()
            val post = w.afterOnset()
            val features = extractor.extract(post)
            val p = classifier.pHollow(features)
            val clipped = TapClipping.isClipped(post)
            val notKnock = !clipped && !TapKnockGate.isKnock(post, w.sampleRate)
            val rejected = clipped || notKnock
            val tap = if (rejected) TapDecision.uncertain(p) else TapDecision.decide(p)
            val spotResult = if (rejected) spot.current() ?: tap else spot.add(p)
            val ms = (System.nanoTime() - t0) / 1e6
            TapEvent(w, features, tap, spotResult, classifier.modelName, classifier.modelVersion, ms, clipped, notKnock)
        }
    }

    fun newSpot() = spot.newSpot()

    fun reset() {
        segmenter.reset()
        spot.newSpot()
    }
}
