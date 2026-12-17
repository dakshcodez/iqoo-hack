package com.gharparakh.tap.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Small radix-2 FFT, pure Kotlin so it runs in JVM unit tests and on the phone.
 * Sizes must be powers of two. Twiddles and bit-reversal tables are cached per instance,
 * so keep one [Fft] per size on hot paths.
 */
class Fft(val size: Int) {
    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two, was $size" }
    }

    private val cosTable = DoubleArray(size / 2) { cos(2.0 * PI * it / size) }
    private val sinTable = DoubleArray(size / 2) { -sin(2.0 * PI * it / size) }
    private val bitRev = IntArray(size).also { table ->
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) table[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** In-place complex FFT of (re, im). */
    fun transform(re: DoubleArray, im: DoubleArray) {
        require(re.size == size && im.size == size)
        for (i in 0 until size) {
            val j = bitRev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var start = 0
            while (start < size) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosTable[k]
                    val wi = sinTable[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr
                    im[j + half] = im[j] - xi
                    re[j] += xr
                    im[j] += xi
                    k += step
                }
                start += len
            }
            len *= 2
        }
    }

    /**
     * Power spectrum |X[k]|^2 for k in 0..size/2 of a real signal. [input] is copied, zero-padded
     * or truncated to [size]; an optional [window] of the same length as [input] is applied first.
     */
    fun powerSpectrum(input: FloatArray, window: DoubleArray? = null): DoubleArray {
        val re = DoubleArray(size)
        val im = DoubleArray(size)
        val n = minOf(input.size, size)
        for (i in 0 until n) re[i] = input[i] * (window?.get(i) ?: 1.0)
        transform(re, im)
        return DoubleArray(size / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
    }

    companion object {
        fun nextPowerOfTwo(n: Int): Int {
            var p = 1
            while (p < n) p = p shl 1
            return p
        }

        /** Periodic Hann window of length [n]. */
        fun hann(n: Int): DoubleArray = DoubleArray(n) { 0.5 - 0.5 * cos(2.0 * PI * it / n) }
    }
}
