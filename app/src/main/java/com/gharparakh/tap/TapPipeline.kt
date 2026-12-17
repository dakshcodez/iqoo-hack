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
)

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
            val features = extractor.extract(w.afterOnset())
            val p = classifier.pHollow(features)
            val tap = TapDecision.decide(p)
            val spotResult = spot.add(p)
            val ms = (System.nanoTime() - t0) / 1e6
            TapEvent(w, features, tap, spotResult, classifier.modelName, classifier.modelVersion, ms)
        }
    }

    fun newSpot() = spot.newSpot()

    fun reset() {
        segmenter.reset()
        spot.newSpot()
    }
}
