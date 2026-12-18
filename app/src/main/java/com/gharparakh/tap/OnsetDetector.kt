package com.gharparakh.tap

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Settings for [OnsetDetector]. Defaults follow ARCHITECTURE.md 5.1 (5 ms frames, running-median
 * noise floor, 250 ms debounce). The threshold values are starting points, not tuned:
 * UNVERIFIED until checked against recorded taps on the iQOO Z10 (logged in docs/validation.md).
 */
data class OnsetConfig(
    val sampleRate: Int = 48_000,
    val frameMs: Double = 5.0,
    /** Length of the history used for the running-median noise floor. */
    val floorWindowMs: Double = 1_000.0,
    /** A frame is an onset when its energy is this many dB above the noise floor. */
    val thresholdDb: Double = 15.0,
    /** ...and also above this absolute level (dBFS of frame RMS), so near-silence never triggers. */
    val minLevelDbfs: Double = -55.0,
    val debounceMs: Double = 250.0,
    /**
     * After an onset, the energy must stay below the threshold this long before a new onset can
     * fire. The beat between two close ringing modes of a hollow tile dips the envelope below the
     * threshold for a few frames; without this hold-off that dip re-arms the detector and one
     * knock counts twice. Real taps come with silence between them. 50 ms is UNVERIFIED on
     * recorded taps.
     */
    val rearmMs: Double = 50.0,
    /** Frames of history needed before the floor is trusted. */
    val warmupMs: Double = 100.0,
    /**
     * Busy-room threshold: an onset must also be [busyMarginDb] above this percentile of the
     * background frame energies. In steady noise (a fan) the percentile sits a few dB over the
     * median and the 15 dB rule decides; in fluctuating noise (speech, traffic) the median sits in
     * the gaps, and this keeps the louder parts of the noise from counting as knocks. On the
     * synthetic benchmark (docs/validation.md) it cut unmatched onsets by 30% and knocks missed at
     * 18 dB or more over the noise by 29%, at a small cost below 18 dB. 90th percentile and 6 dB
     * are UNVERIFIED on recorded taps.
     */
    val busyPercentile: Double = 0.9,
    val busyMarginDb: Double = 6.0,
    /**
     * Frames this long after an onset are left out of the busy percentile (not the median), so a
     * run of knocks does not raise the bar above the next one. Without it, synthetic hollow taps
     * 0.45 s apart were missed twice as often. UNVERIFIED on recorded taps.
     */
    val eventHoldMs: Double = 300.0,
    /**
     * A frame this many dB above every frame since the last onset starts a new onset even inside
     * the debounce and re-arm, so a weak false trigger (a syllable, a click) cannot block a real
     * knock that follows within 250 ms. A coin's bounce and a beating ring are quieter than the
     * knock itself, so they never get past it. Only from [overrideAfterMs] after the onset, so the
     * knock's own peak (the onset frame can catch just its first samples) is already counted.
     * 10 dB and 20 ms are UNVERIFIED on recorded taps.
     */
    val overrideDb: Double = 10.0,
    val overrideAfterMs: Double = 20.0,
    /**
     * No onset fires until this much live (not digitally silent) audio has been seen. Live capture
     * needs it: on the iQOO Z10 the UNPROCESSED source starts with about 285 ms of digital zeros
     * (device audit), and the first live frames after them (the mic powering up and settling) read
     * as an onset against a floor that has seen almost nothing. Measured on the iQOO Z10: with no
     * hold, opening the Tap screen gave a "tap" on 2 of 3 opens with nobody touching the phone.
     * 0 for offline WAVs, which start in the middle of real audio. 1000 ms in the app is UNVERIFIED
     * beyond that check.
     */
    val startupHoldMs: Double = 0.0,
) {
    val frameSize: Int get() = (sampleRate * frameMs / 1000.0).roundToInt()
    val floorFrames: Int get() = max(1, (floorWindowMs / frameMs).roundToInt())
    val debounceSamples: Long get() = (sampleRate * debounceMs / 1000.0).toLong()
    val warmupFrames: Int get() = max(1, (warmupMs / frameMs).roundToInt())
    val rearmFrames: Int get() = max(1, (rearmMs / frameMs).roundToInt())
    val eventHoldFrames: Int get() = (eventHoldMs / frameMs).roundToInt()
    val overrideAfterFrames: Int get() = (overrideAfterMs / frameMs).roundToInt()
    val startupHoldFrames: Int get() = (startupHoldMs / frameMs).roundToInt()
}

/**
 * Streaming tap onset detector: short-time energy in fixed frames against an adaptive noise
 * floor (running median of recent frame energies) and a busy-room level (a high percentile of the
 * recent background), so the threshold follows both the level and the variability of the noise. Feed it consecutive audio blocks of any size
 * with [process]; it returns the absolute sample indices of detected onsets.
 *
 * Pure Kotlin, no Android types, so it is unit-tested on the JVM.
 */
class OnsetDetector(val config: OnsetConfig = OnsetConfig()) {
    private val frameSize = config.frameSize
    private val frame = FloatArray(frameSize)
    private var frameFill = 0

    /** Absolute index of the first sample of the frame being filled. */
    private var frameStart = 0L

    private val history = DoubleArray(config.floorFrames)
    /** history[i] was within [OnsetConfig.eventHoldMs] after an onset. */
    private val historyInEvent = BooleanArray(config.floorFrames)
    private var historyCount = 0
    private var historyPos = 0
    private val sortScratch = DoubleArray(config.floorFrames)
    private var framesSinceOnset = Int.MAX_VALUE
    /** Complete frames that were not digital silence. */
    private var liveFrames = 0

    private var lastOnset = Long.MIN_VALUE / 2
    /** Complete frames below the threshold since the last frame above it. */
    private var quietFrames = Int.MAX_VALUE

    private val thresholdRatio = 10.0.pow(config.thresholdDb / 10.0)
    private val busyRatio = 10.0.pow(config.busyMarginDb / 10.0)
    private val overrideRatio = 10.0.pow(config.overrideDb / 10.0)
    /** Loudest frame energy since the last onset. */
    private var eventPeak = Double.POSITIVE_INFINITY
    private val minEnergy = 10.0.pow(config.minLevelDbfs / 10.0)

    /** Latest noise floor in dBFS (frame RMS), for the UI and telemetry. */
    var noiseFloorDbfs: Double = Double.NEGATIVE_INFINITY
        private set

    /** Latest busy-room level ([OnsetConfig.busyPercentile] of the background) in dBFS. */
    var busyLevelDbfs: Double = Double.NEGATIVE_INFINITY
        private set

    /**
     * How far the busy level sits above the noise floor, in dB: about 2 to 4 in steady noise,
     * more when the room is noisy in bursts (talking, traffic), when knocks are missed and false
     * knocks are likely.
     */
    val noiseSpreadDb: Double get() = if (noiseFloorDbfs.isFinite() && busyLevelDbfs.isFinite()) busyLevelDbfs - noiseFloorDbfs else 0.0

    /** Energy of the most recent complete frame in dBFS, for level meters. */
    var lastFrameDbfs: Double = Double.NEGATIVE_INFINITY
        private set

    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<Long> {
        var onsets: MutableList<Long>? = null
        var i = 0
        while (i < length) {
            val n = minOf(frameSize - frameFill, length - i)
            System.arraycopy(samples, offset + i, frame, frameFill, n)
            frameFill += n
            i += n
            if (frameFill == frameSize) {
                val onset = onFrame()
                if (onset != null) (onsets ?: mutableListOf<Long>().also { onsets = it }).add(onset)
                frameStart += frameSize
                frameFill = 0
            }
        }
        return onsets ?: emptyList()
    }

    fun reset() {
        frameFill = 0
        frameStart = 0
        historyCount = 0
        historyPos = 0
        lastOnset = Long.MIN_VALUE / 2
        quietFrames = Int.MAX_VALUE
        framesSinceOnset = Int.MAX_VALUE
        liveFrames = 0
        eventPeak = Double.POSITIVE_INFINITY
        noiseFloorDbfs = Double.NEGATIVE_INFINITY
        busyLevelDbfs = Double.NEGATIVE_INFINITY
        lastFrameDbfs = Double.NEGATIVE_INFINITY
    }

    private fun onFrame(): Long? {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        val energy = sum / frameSize
        lastFrameDbfs = toDb(energy)
        // Digital silence (capture start-up, a muted mic) is not room noise: keep it out of the
        // floor, or the floor learns "silence is zero" and the first live frame becomes an onset.
        if (energy == 0.0) return null
        liveFrames++

        var result: Long? = null
        if (historyCount >= config.warmupFrames) {
            val floor = median()
            noiseFloorDbfs = toDb(floor)
            val busy = busyLevel()
            busyLevelDbfs = toDb(busy)
            val threshold = maxOf(floor * thresholdRatio, busy * busyRatio, minEnergy)
            if (energy > threshold && liveFrames <= config.startupHoldFrames) {
                // Still settling after start-up: count the frame as loud so no onset fires on its tail.
                quietFrames = 0
            } else if (energy > threshold) {
                val ready = quietFrames >= config.rearmFrames && frameStart - lastOnset >= config.debounceSamples
                val louder = framesSinceOnset >= config.overrideAfterFrames && energy > eventPeak * overrideRatio
                if (ready || louder) {
                    val onset = refine()
                    lastOnset = onset
                    result = onset
                    framesSinceOnset = 0
                    eventPeak = energy
                }
                quietFrames = 0
            } else if (quietFrames < Int.MAX_VALUE) {
                quietFrames++
            }
        }

        if (framesSinceOnset > 0) eventPeak = max(eventPeak, energy)
        history[historyPos] = energy
        historyInEvent[historyPos] = framesSinceOnset < config.eventHoldFrames
        if (framesSinceOnset < Int.MAX_VALUE) framesSinceOnset++
        historyPos = (historyPos + 1) % history.size
        if (historyCount < history.size) historyCount++
        return result
    }

    /** First sample in the frame that reaches 30% of the frame's peak: tighter than the frame start. */
    private fun refine(): Long {
        var peak = 0f
        for (s in frame) peak = max(peak, abs(s))
        val level = 0.3f * peak
        for (j in frame.indices) if (abs(frame[j]) >= level) return frameStart + j
        return frameStart
    }

    /** [OnsetConfig.busyPercentile] of the history frames outside knocks; 0 if there are none. */
    private fun busyLevel(): Double {
        var n = 0
        for (i in 0 until historyCount) if (!historyInEvent[i]) sortScratch[n++] = history[i]
        if (n == 0) return 0.0
        java.util.Arrays.sort(sortScratch, 0, n)
        return sortScratch[(config.busyPercentile * (n - 1)).toInt()]
    }

    private fun median(): Double {
        System.arraycopy(history, 0, sortScratch, 0, historyCount)
        java.util.Arrays.sort(sortScratch, 0, historyCount)
        val mid = historyCount / 2
        return if (historyCount % 2 == 1) sortScratch[mid] else 0.5 * (sortScratch[mid - 1] + sortScratch[mid])
    }

    private fun toDb(energy: Double): Double =
        if (energy <= 0.0) Double.NEGATIVE_INFINITY else 10.0 * log10(energy)
}
