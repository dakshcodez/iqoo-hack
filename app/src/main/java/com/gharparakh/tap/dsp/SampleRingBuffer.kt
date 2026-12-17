package com.gharparakh.tap.dsp

/**
 * Fixed-capacity ring buffer of mono float samples that remembers the absolute index of every
 * sample written since creation. The onset detector reports absolute indices, and the tap
 * segmenter cuts windows by absolute index, so the two never disagree about where a tap is.
 *
 * Single writer, single reader; callers synchronise externally if they cross threads.
 */
class SampleRingBuffer(val capacity: Int) {
    private val data = FloatArray(capacity)

    /** Absolute index of the next sample to be written (= total samples written so far). */
    var writeIndex: Long = 0L
        private set

    /** Absolute index of the oldest sample still held. */
    val oldestIndex: Long get() = maxOf(0L, writeIndex - capacity)

    fun write(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        for (i in 0 until length) {
            data[((writeIndex + i) % capacity).toInt()] = samples[offset + i]
        }
        writeIndex += length
    }

    /** Forgets everything and restarts absolute indices at zero. */
    fun clear() {
        writeIndex = 0L
    }

    /** True if every sample in [from, from + length) is still in the buffer. */
    fun contains(from: Long, length: Int): Boolean =
        from >= oldestIndex && from + length <= writeIndex

    /** Copies [length] samples starting at absolute index [from]. Throws if they are not held. */
    fun read(from: Long, length: Int): FloatArray {
        require(contains(from, length)) {
            "samples [$from, ${from + length}) not in buffer [$oldestIndex, $writeIndex)"
        }
        return FloatArray(length) { data[((from + it) % capacity).toInt()] }
    }

    /** The most recent [length] samples (fewer if not enough have been written). */
    fun latest(length: Int): FloatArray {
        val n = minOf(length.toLong(), writeIndex - oldestIndex).toInt()
        return read(writeIndex - n, n)
    }
}
