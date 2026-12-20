package com.gharparakh.tap

import com.gharparakh.tap.dsp.Fft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Feature vector for one tap, version [VERSION]. The order and definitions here are a contract
 * with the Python port in ml/tap/features.py, which trains the learned classifier: change both
 * together, bump [VERSION], and re-run the parity check in ml/tap/README.md.
 */
class TapFeatures(val values: DoubleArray) {
    init {
        require(values.size == NAMES.size) { "expected ${NAMES.size} features, got ${values.size}" }
    }

    operator fun get(name: String): Double = values[index(name)]

    val peakDbfs get() = values[0]
    val rmsDbfs get() = values[1]
    val decayMs get() = values[2]
    val ringRatioDb get() = values[3]
    val centroidHz get() = values[4]
    val rolloffHz get() = values[5]
    val dominantHz get() = values[6]
    val zeroCrossingsPerSecond get() = values[7]
    val attackLowDb get() = values[index("attack_low_db")]
    val attackCentroidHz get() = values[index("attack_centroid_hz")]
    val peakQ get() = values[index("peak_q")]
    val centroidShiftOct get() = values[index("centroid_shift_oct")]
    val bandwidthHz get() = values[index("bandwidth_hz")]
    val flatnessDb get() = values[index("flatness_db")]

    override fun toString(): String =
        NAMES.zip(values.toList()).joinToString(prefix = "TapFeatures(", postfix = ")") { (n, v) -> "$n=${"%.3f".format(v)}" }

    companion object {
        const val VERSION = "tapfeat-v4"
        const val BAND_COUNT = 8
        const val MFCC_COUNT = 13

        val NAMES: List<String> = buildList {
            addAll(listOf("peak_dbfs", "rms_dbfs", "decay_ms", "ring_ratio_db", "centroid_hz", "rolloff_hz", "dominant_hz", "zcr_hz"))
            for (i in 0 until BAND_COUNT) add("band$i")
            for (i in 0 until MFCC_COUNT) add("mfcc$i")
            for (i in 0 until MFCC_COUNT) add("dmfcc$i")
            addAll(listOf("attack_low_db", "attack_centroid_hz", "peak_q", "centroid_shift_oct", "bandwidth_hz", "flatness_db"))
        }

        private val indexByName = NAMES.withIndex().associate { (i, n) -> n to i }
        fun index(name: String): Int = indexByName[name] ?: throw IllegalArgumentException("unknown feature $name")
    }
}

/**
 * Computes [TapFeatures] from the samples after a tap onset (ARCHITECTURE.md 5.1 step 3).
 *
 * Definitions (all mirrored in ml/tap/features.py):
 * - peak_dbfs, rms_dbfs: over the whole post-onset window.
 * - decay_ms: envelope is RMS in 2 ms hops; time from the envelope peak to the first hop at least
 *   20 dB below it. If it never gets there, the time to the end of the window.
 * - ring_ratio_db: energy in 50..200 ms over energy in 0..50 ms, in dB. Long ringing raises it.
 * - Spectrum: Hann window over the whole post-onset window, zero-padded to a power of two.
 *   centroid_hz uses magnitudes; rolloff_hz is where cumulative power reaches 85%;
 *   dominant_hz is the peak power bin at or above 50 Hz.
 * - zcr_hz: zero crossings per second (per sample would differ between 44.1 and 48 kHz).
 * - band0..7: share of spectral power in 8 log-spaced bands from 100 Hz to min(16 kHz, Nyquist), in dB.
 * - mfcc0..12: MFCCs (40 HTK mel bands from 20 Hz to min(16 kHz, Nyquist), band energy divided by
 *   sampleRate * nfft so it does not depend on the sample rate, natural log, orthonormal DCT-II)
 *   of the early part (0..50 ms). dmfcc0..12: MFCCs of the late part (50..200 ms) minus the early ones.
 * - Added in tapfeat-v3, from the tap-test literature (DECISIONS.md, 2026-12-18):
 *   - attack_low_db: share of the power from 50 Hz to 1 kHz in the first 20 ms, in dB. A void
 *     softens the contact and lowers the plate modes, so more of the attack sits below 1 kHz. The
 *     first 20 ms, not the whole window, because later the room's reverb and noise take over.
 *   - attack_centroid_hz: spectral centroid (magnitudes) of the first 20 ms.
 *   - peak_q: dominant frequency over the half-power bandwidth of its peak (interpolated between
 *     bins, at least one bin wide). A lightly damped plate over a void rings with a sharp peak.
 *   - centroid_shift_oct: log2((centroid of 50..200 ms + 1) / (centroid of 0..50 ms + 1)).
 */
class TapFeatureExtractor(val sampleRate: Int) {
    private val ffts = HashMap<Int, Fft>()
    private val windows = HashMap<Int, DoubleArray>()
    private val melBanks = HashMap<Int, Array<DoubleArray>>()

    fun extract(postOnset: FloatArray): TapFeatures {
        require(postOnset.isNotEmpty())
        val v = DoubleArray(TapFeatures.NAMES.size)

        var peak = 0.0
        var sumSq = 0.0
        for (s in postOnset) {
            peak = max(peak, abs(s.toDouble()))
            sumSq += s.toDouble() * s
        }
        v[0] = db20(peak)
        v[1] = db10(sumSq / postOnset.size)
        v[2] = decayMs(postOnset)

        val earlyEnd = min(postOnset.size, samplesFor(EARLY_MS))
        val early = postOnset.copyOfRange(0, earlyEnd)
        val late = if (earlyEnd < postOnset.size) postOnset.copyOfRange(earlyEnd, postOnset.size) else FloatArray(0)
        v[3] = db10(energy(late) + EPS) - db10(energy(early) + EPS)

        val nfft = Fft.nextPowerOfTwo(postOnset.size)
        val power = fft(nfft).powerSpectrum(postOnset, window(postOnset.size))
        val binHz = sampleRate.toDouble() / nfft
        var magSum = 0.0
        var weighted = 0.0
        var total = 0.0
        for (k in power.indices) {
            val m = sqrt(power[k])
            magSum += m
            weighted += m * k * binHz
            total += power[k]
        }
        v[4] = if (magSum > 0) weighted / magSum else 0.0
        var cumulative = 0.0
        var rolloff = 0.0
        for (k in power.indices) {
            cumulative += power[k]
            if (cumulative >= ROLLOFF * total) { rolloff = k * binHz; break }
        }
        v[5] = rolloff
        var best = -1.0
        var bestK = 0
        val minK = (DOMINANT_MIN_HZ / binHz).let { kotlin.math.ceil(it).toInt() }
        for (k in minK until power.size) if (power[k] > best) { best = power[k]; bestK = k }
        v[6] = bestK * binHz

        var crossings = 0
        for (i in 1 until postOnset.size) {
            if ((postOnset[i - 1] >= 0f) != (postOnset[i] >= 0f)) crossings++
        }
        v[7] = if (postOnset.size > 1) crossings.toDouble() * sampleRate / (postOnset.size - 1) else 0.0

        val hiEdge = min(BAND_HI_HZ, sampleRate / 2.0)
        for (b in 0 until TapFeatures.BAND_COUNT) {
            val lo = BAND_LO_HZ * (hiEdge / BAND_LO_HZ).pow(b.toDouble() / TapFeatures.BAND_COUNT)
            val hi = BAND_LO_HZ * (hiEdge / BAND_LO_HZ).pow((b + 1).toDouble() / TapFeatures.BAND_COUNT)
            var e = 0.0
            for (k in power.indices) {
                val f = k * binHz
                if (f >= lo && f < hi) e += power[k]
            }
            v[8 + b] = db10(e / (total + EPS) + EPS)
        }

        val mEarly = mfcc(early)
        val mLate = if (late.isNotEmpty()) mfcc(late) else mEarly
        val base = 8 + TapFeatures.BAND_COUNT
        for (i in 0 until TapFeatures.MFCC_COUNT) {
            v[base + i] = mEarly[i]
            v[base + TapFeatures.MFCC_COUNT + i] = mLate[i] - mEarly[i]
        }

        val i = base + 2 * TapFeatures.MFCC_COUNT
        val attack = postOnset.copyOfRange(0, min(postOnset.size, samplesFor(ATTACK_MS)))
        val (pa, binA) = spectrum(attack)
        var low = 0.0
        var all = 0.0
        for (k in pa.indices) {
            val f = k * binA
            if (f >= DOMINANT_MIN_HZ && f < LOW_HZ) low += pa[k]
            all += pa[k]
        }
        v[i] = db10(low / (all + EPS) + EPS)
        v[i + 1] = centroid(pa, binA)
        v[i + 2] = peakQ(power, binHz)
        val cEarly = spectrum(early).let { (p, b) -> centroid(p, b) }
        val cLate = if (late.isNotEmpty()) spectrum(late).let { (p, b) -> centroid(p, b) } else cEarly
        v[i + 3] = ln((cLate + 1.0) / (cEarly + 1.0)) / ln(2.0)

        var varSum = 0.0
        for (k in power.indices) {
            val m = sqrt(power[k])
            val df = k * binHz - v[4]
            varSum += m * df * df
        }
        v[i + 4] = if (magSum > 0.0) sqrt(varSum / magSum) else 0.0

        var flatArith = 0.0
        var flatLogGeom = 0.0
        var flatCount = 0
        for (k in power.indices) {
            val f = k * binHz
            if (f >= DOMINANT_MIN_HZ && f < hiEdge) {
                val pk = power[k] + EPS
                flatArith += pk
                flatLogGeom += ln(pk)
                flatCount++
            }
        }
        v[i + 5] = if (flatCount > 0 && flatArith > 0.0) {
            10.0 * ((flatLogGeom / flatCount) / ln(10.0) - log10(flatArith / flatCount))
        } else {
            0.0
        }
        return TapFeatures(v)
    }

    internal fun decayMs(x: FloatArray): Double {
        val hop = max(1, samplesFor(ENVELOPE_HOP_MS))
        val hops = x.size / hop
        if (hops == 0) return 0.0
        val env = DoubleArray(hops) { h ->
            var s = 0.0
            for (i in h * hop until (h + 1) * hop) s += x[i].toDouble() * x[i]
            s / hop
        }
        var peakIdx = 0
        for (h in env.indices) if (env[h] > env[peakIdx]) peakIdx = h
        val target = env[peakIdx] * 10.0.pow(-DECAY_DB / 10.0)
        var end = hops
        for (h in peakIdx + 1 until hops) if (env[h] <= target) { end = h; break }
        return (end - peakIdx) * hop * 1000.0 / sampleRate
    }

    /** Hann-windowed power spectrum of [x], zero-padded to a power of two, and its bin width in Hz. */
    private fun spectrum(x: FloatArray): Pair<DoubleArray, Double> {
        val nfft = Fft.nextPowerOfTwo(max(x.size, 2))
        return fft(nfft).powerSpectrum(x, window(x.size)) to sampleRate.toDouble() / nfft
    }

    private fun centroid(p: DoubleArray, binHz: Double): Double {
        var magSum = 0.0
        var weighted = 0.0
        for (k in p.indices) {
            val m = sqrt(p[k])
            magSum += m
            weighted += m * k * binHz
        }
        return if (magSum > 0) weighted / magSum else 0.0
    }

    /** Dominant peak frequency over its half-power bandwidth, as features.peak_q in Python. */
    internal fun peakQ(p: DoubleArray, binHz: Double): Double {
        val minK = kotlin.math.ceil(DOMINANT_MIN_HZ / binHz).toInt()
        var k0 = minK
        for (k in minK until p.size) if (p[k] > p[k0]) k0 = k
        val half = p[k0] / 2.0
        if (half <= 0.0) return 0.0
        var k = k0
        while (k > minK && p[k - 1] > half) k--
        val left = if (k > minK) (k - 1) + (half - p[k - 1]) / (p[k] - p[k - 1]) else minK.toDouble()
        k = k0
        while (k < p.size - 1 && p[k + 1] > half) k++
        val right = if (k < p.size - 1) k + (p[k] - half) / (p[k] - p[k + 1]) else (p.size - 1).toDouble()
        val bw = max(right - left, 1.0) * binHz
        return k0 * binHz / bw
    }

    internal fun mfcc(x: FloatArray): DoubleArray {
        val nfft = Fft.nextPowerOfTwo(max(x.size, 2))
        val power = fft(nfft).powerSpectrum(x, window(x.size))
        val bank = melBank(nfft)
        val norm = sampleRate.toDouble() * nfft
        val logMel = DoubleArray(MEL_BANDS) { m ->
            var e = 0.0
            val w = bank[m]
            for (k in w.indices) e += w[k] * power[k]
            ln(e / norm + 1e-20)
        }
        return DoubleArray(TapFeatures.MFCC_COUNT) { c ->
            var s = 0.0
            for (m in 0 until MEL_BANDS) s += logMel[m] * cos(PI * c * (m + 0.5) / MEL_BANDS)
            s * if (c == 0) sqrt(1.0 / MEL_BANDS) else sqrt(2.0 / MEL_BANDS)
        }
    }

    private fun melBank(nfft: Int): Array<DoubleArray> = melBanks.getOrPut(nfft) {
        val bins = nfft / 2 + 1
        val binHz = sampleRate.toDouble() / nfft
        val melLo = hzToMel(MEL_LO_HZ)
        val melHi = hzToMel(min(MEL_HI_HZ, sampleRate / 2.0))
        val points = DoubleArray(MEL_BANDS + 2) { melToHz(melLo + (melHi - melLo) * it / (MEL_BANDS + 1)) }
        Array(MEL_BANDS) { m ->
            val l = points[m]; val c = points[m + 1]; val r = points[m + 2]
            DoubleArray(bins) { k ->
                val f = k * binHz
                when {
                    f <= l || f >= r -> 0.0
                    f <= c -> (f - l) / (c - l)
                    else -> (r - f) / (r - c)
                }
            }
        }
    }

    private fun fft(n: Int) = ffts.getOrPut(n) { Fft(n) }
    private fun window(n: Int) = windows.getOrPut(n) { Fft.hann(n) }
    private fun samplesFor(ms: Double) = (sampleRate * ms / 1000.0).roundToInt()

    companion object {
        const val EARLY_MS = 50.0
        const val ATTACK_MS = 20.0
        const val LOW_HZ = 1_000.0
        const val ENVELOPE_HOP_MS = 2.0
        const val DECAY_DB = 20.0
        const val ROLLOFF = 0.85
        const val DOMINANT_MIN_HZ = 50.0
        const val BAND_LO_HZ = 100.0
        const val BAND_HI_HZ = 16_000.0
        const val MEL_BANDS = 40
        const val MEL_LO_HZ = 20.0
        const val MEL_HI_HZ = 16_000.0
        private const val EPS = 1e-12

        fun hzToMel(hz: Double) = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
        private fun energy(x: FloatArray): Double { var s = 0.0; for (v in x) s += v.toDouble() * v; return s }
        private fun db10(e: Double) = 10.0 * log10(max(e, 1e-20))
        private fun db20(a: Double) = 20.0 * log10(max(a, 1e-10))
    }
}
