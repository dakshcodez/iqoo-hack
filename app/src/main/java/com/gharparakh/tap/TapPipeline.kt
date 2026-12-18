package com.gharparakh.tap

import kotlin.math.abs
import kotlin.math.log10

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
    /** Part of [notKnock]: the peak was below the loudness gate, so the message asks for a firmer knock. */
    val tooQuiet: Boolean = false,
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

    /** Peak |sample| of [samples] in dBFS. */
    fun peakDbfs(samples: FloatArray): Double {
        var peak = 0f
        for (s in samples) peak = maxOf(peak, abs(s))
        return if (peak <= 0f) Double.NEGATIVE_INFINITY else 20.0 * log10(peak.toDouble())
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
    tapsPerSpot: Int = SpotAccumulator.DEFAULT_TAPS,
    /**
     * A sound whose peak stays below this (dBFS) is too quiet to be a knock near the phone and is
     * treated like the knock gate's rejects. null turns the check off (offline WAVs, tests). The
     * app uses [LIVE_MIN_PEAK_DBFS].
     */
    private val minPeakDbfs: Double? = null,
    /**
     * A knock must also peak this many dB above the noise floor (frame RMS). Room noise peaks sit
     * roughly 10 to 15 dB over its RMS, so this keeps ambient sound from ever getting a Solid or
     * Hollow verdict. null turns it off. The app uses [LIVE_MIN_PEAK_OVER_FLOOR_DB].
     */
    private val minPeakOverFloorDb: Double? = null,
) {
    val segmenter = TapSegmenter(onsetConfig)
    /** Onsets before this absolute sample index are dropped without a result: see [muteUntil]. */
    private var mutedUntil = Long.MIN_VALUE

    /**
     * Drops every onset before [sampleIndex]. The app calls it when it vibrates the phone: the
     * motor sits a few cm from the microphone, and its buzz must never be heard as the next knock.
     */
    fun muteUntil(sampleIndex: Long) {
        mutedUntil = maxOf(mutedUntil, sampleIndex)
    }
    private val extractor = TapFeatureExtractor(onsetConfig.sampleRate)
    private val spot = SpotAccumulator(tapsPerSpot)

    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<TapEvent> {
        val windows = segmenter.process(samples, offset, length)
        if (windows.isEmpty()) return emptyList()
        return windows.filter { it.onsetIndex >= mutedUntil }.map { w ->
            val t0 = System.nanoTime()
            val post = w.afterOnset()
            val features = extractor.extract(post)
            val p = classifier.pHollow(features)
            val clipped = TapClipping.isClipped(post)
            val peak = TapKnockGate.peakDbfs(post)
            val floor = segmenter.detector.noiseFloorDbfs
            val tooQuiet = (minPeakDbfs != null && peak < minPeakDbfs) ||
                (minPeakOverFloorDb != null && floor.isFinite() && peak - floor < minPeakOverFloorDb)
            val notKnock = !clipped && (tooQuiet || !TapKnockGate.isKnock(post, w.sampleRate))
            val rejected = clipped || notKnock
            val tap = if (rejected) TapDecision.uncertain(p) else TapDecision.decide(p)
            val spotResult = if (rejected) spot.current() ?: tap else spot.add(p)
            val ms = (System.nanoTime() - t0) / 1e6
            TapEvent(w, features, tap, spotResult, classifier.modelName, classifier.modelVersion, ms, clipped, notKnock, !clipped && tooQuiet)
        }
    }

    fun newSpot() = spot.newSpot()

    companion object {
        /**
         * Measured on the iQOO Z10 on 2026-12-19: real knuckle and coin knocks on a wall peaked at
         * -40 to -45 dBFS over a -69 to -75 dBFS floor, and -40 rejected every one of them. -50 keeps
         * those knocks; the 20 dB over-floor rule and the knock-shape gate still stop room noise
         * (docs/validation.md).
         */
        const val LIVE_MIN_PEAK_DBFS = -50.0

        /**
         * UNVERIFIED on recorded knocks; see [minPeakOverFloorDb]. 30 dB rejected a clean synthetic
         * knock peaking at -26 dBFS over a -55 dBFS floor, and on a noisy site (a -36 dBFS floor) it
         * would need a knock near clipping. At 20 dB this rule only stops sounds barely above the
         * room; short noise bursts can still pass, so the start-up hold, the haptic mute and the
         * knock-shape gate carry the "nobody knocking" case (docs/validation.md, 2026-12-18).
         */
        const val LIVE_MIN_PEAK_OVER_FLOOR_DB = 20.0
    }

    fun reset() {
        segmenter.reset()
        spot.newSpot()
    }
}
