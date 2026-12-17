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
        // Feed in chunks well under the buffer size, so a long block (a whole WAV file in a test or
        // an import) cannot push a tap out of the buffer before its window is cut.
        val chunk = maxOf(1, buffer.capacity / 4)
        var ready: MutableList<TapWindow>? = null
        var i = 0
        while (i < length) {
            val n = minOf(chunk, length - i)
            buffer.write(samples, offset + i, n)
            pending.addAll(detector.process(samples, offset + i, n))
            i += n
            while (pending.isNotEmpty()) {
                val onset = pending.first()
                if (buffer.writeIndex < onset + postSamples) break
                pending.removeFirst()
                if (onset < buffer.oldestIndex) continue
                val start = maxOf(buffer.oldestIndex, onset - preSamples)
                val pre = (onset - start).toInt()
                val windowLength = pre + postSamples
                if (buffer.contains(start, windowLength)) {
                    (ready ?: mutableListOf<TapWindow>().also { ready = it })
                        .add(TapWindow(onset, sampleRate, pre, buffer.read(start, windowLength)))
                }
            }
        }
        return ready ?: emptyList()
    }

    fun reset() {
        detector.reset()
        buffer.clear()
        pending.clear()
    }
}
