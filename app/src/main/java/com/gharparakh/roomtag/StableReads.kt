package com.gharparakh.roomtag

/**
 * Accepts a scanned payload only after [needed] decodes in a row agree, so a single stray read
 * never switches rooms. Frames that decode nothing are not reported here and do not break the
 * run, but a pause longer than [maxGapMs] does, and so does a different payload. Each run fires
 * once: holding the code in view does not fire again until the run is broken.
 *
 * Pure logic with the clock passed in, so it is unit-tested on the JVM.
 */
class StableReads(private val needed: Int = 2, private val maxGapMs: Long = 1_000) {
    init {
        require(needed >= 1)
    }

    private var last: String? = null
    private var count = 0
    private var lastAt = 0L

    /** Returns true exactly when [payload] has just been read [needed] times in a row. */
    fun offer(payload: String, nowMs: Long): Boolean {
        if (payload == last && nowMs - lastAt <= maxGapMs) {
            count++
        } else {
            last = payload
            count = 1
        }
        lastAt = nowMs
        return count == needed
    }
}
