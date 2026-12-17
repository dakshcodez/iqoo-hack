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
 * The pure-Kotlin TapSound pipeline: audio blocks in, [TapEvent]s out. Android-specific capture,
 * haptics and UI wrap around this; everything in here runs in JVM tests on recorded WAVs.
 * Not thread-safe: call from one thread (the tap dispatcher).
 */
class TapPipeline(
    var classifier: TapClassifier,
    onsetConfig: OnsetConfig = OnsetConfig(),
    tapsPerSpot: Int = 3,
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
            val tap = if (clipped) TapDecision.uncertain(p) else TapDecision.decide(p)
            val spotResult = if (clipped) spot.current() ?: tap else spot.add(p)
            val ms = (System.nanoTime() - t0) / 1e6
            TapEvent(w, features, tap, spotResult, classifier.modelName, classifier.modelVersion, ms, clipped)
        }
    }

    fun newSpot() = spot.newSpot()

    fun reset() {
        segmenter.reset()
        spot.newSpot()
    }
}
