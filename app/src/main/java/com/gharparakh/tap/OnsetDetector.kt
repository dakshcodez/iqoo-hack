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
) {
    val frameSize: Int get() = (sampleRate * frameMs / 1000.0).roundToInt()
    val floorFrames: Int get() = max(1, (floorWindowMs / frameMs).roundToInt())
    val debounceSamples: Long get() = (sampleRate * debounceMs / 1000.0).toLong()
    val warmupFrames: Int get() = max(1, (warmupMs / frameMs).roundToInt())
    val rearmFrames: Int get() = max(1, (rearmMs / frameMs).roundToInt())
}

/**
 * Streaming tap onset detector: short-time energy in fixed frames against an adaptive noise
 * floor (running median of recent frame energies). Feed it consecutive audio blocks of any size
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
    private var historyCount = 0
    private var historyPos = 0
    private val sortScratch = DoubleArray(config.floorFrames)

    private var lastOnset = Long.MIN_VALUE / 2
    /** Complete frames below the threshold since the last frame above it. */
    private var quietFrames = Int.MAX_VALUE

    private val thresholdRatio = 10.0.pow(config.thresholdDb / 10.0)
    private val minEnergy = 10.0.pow(config.minLevelDbfs / 10.0)

    /** Latest noise floor in dBFS (frame RMS), for the UI and telemetry. */
    var noiseFloorDbfs: Double = Double.NEGATIVE_INFINITY
        private set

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
        noiseFloorDbfs = Double.NEGATIVE_INFINITY
        lastFrameDbfs = Double.NEGATIVE_INFINITY
    }

    private fun onFrame(): Long? {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        val energy = sum / frameSize
        lastFrameDbfs = toDb(energy)

        var result: Long? = null
        if (historyCount >= config.warmupFrames) {
            val floor = median()
            noiseFloorDbfs = toDb(floor)
            val above = energy > floor * thresholdRatio && energy > minEnergy
            if (above) {
                if (quietFrames >= config.rearmFrames && frameStart - lastOnset >= config.debounceSamples) {
                    val onset = refine()
                    lastOnset = onset
                    result = onset
                }
                quietFrames = 0
            } else if (quietFrames < Int.MAX_VALUE) {
                quietFrames++
            }
        }

        history[historyPos] = energy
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

    private fun median(): Double {
        System.arraycopy(history, 0, sortScratch, 0, historyCount)
        java.util.Arrays.sort(sortScratch, 0, historyCount)
        val mid = historyCount / 2
        return if (historyCount % 2 == 1) sortScratch[mid] else 0.5 * (sortScratch[mid - 1] + sortScratch[mid])
    }

    private fun toDb(energy: Double): Double =
        if (energy <= 0.0) Double.NEGATIVE_INFINITY else 10.0 * log10(energy)
}
