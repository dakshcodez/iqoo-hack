package com.gharparakh.tap

import com.gharparakh.tap.dsp.SampleRingBuffer
import kotlin.math.roundToInt

/** One cut-out tap: [samples] runs from [preSamples] before the onset to the end of the window. */
class TapWindow(
    val onsetIndex: Long,
    val sampleRate: Int,
    val preSamples: Int,
    val samples: FloatArray,
) {
    /** Samples from the onset onwards. */
    fun afterOnset(): FloatArray = samples.copyOfRange(preSamples, samples.size)
}

/**
 * Glue between raw audio and taps: keeps a ring buffer of recent audio, runs the onset detector
 * and, once enough audio after an onset has arrived, cuts the window ARCHITECTURE.md 5.1 asks for
 * (10 ms before the onset to 200 ms after).
 */
class TapSegmenter(
    val onsetConfig: OnsetConfig = OnsetConfig(),
    preMs: Double = 10.0,
    postMs: Double = 200.0,
    bufferSeconds: Double = 2.0,
) {
    val sampleRate = onsetConfig.sampleRate
    val detector = OnsetDetector(onsetConfig)
    val buffer = SampleRingBuffer((sampleRate * bufferSeconds).roundToInt())
    private val preSamples = (sampleRate * preMs / 1000.0).roundToInt()
    private val postSamples = (sampleRate * postMs / 1000.0).roundToInt()
    private val pending = ArrayDeque<Long>()

    /** Feeds a block of audio and returns every tap whose window is now complete. */
    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): List<TapWindow> {
        buffer.write(samples, offset, length)
        pending.addAll(detector.process(samples, offset, length))
        if (pending.isEmpty()) return emptyList()
        val ready = ArrayList<TapWindow>(1)
        while (pending.isNotEmpty()) {
            val onset = pending.first()
            if (buffer.writeIndex < onset + postSamples) break
            pending.removeFirst()
            val start = maxOf(buffer.oldestIndex, onset - preSamples)
            val pre = (onset - start).toInt()
            val length2 = pre + postSamples
            if (buffer.contains(start, length2)) {
                ready += TapWindow(onset, sampleRate, pre, buffer.read(start, length2))
            }
        }
        return ready
    }

    fun reset() {
        detector.reset()
        buffer.clear()
        pending.clear()
    }
}
