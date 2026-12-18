package com.gharparakh.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * A stationary phone with simulated sensor noise: how far do the level's readings wander?
 *
 * The noise is white and Gaussian on each axis. 0.02 m/s^2 is an assumed figure for a phone
 * accelerometer at 50 Hz and 0.05 a pessimistic one; neither is measured on our phones yet
 * (UNVERIFIED). The report goes to app/build/geo-bench/level-noise.txt.
 */
class LevelNoiseTest {
    private val g = 9.80665

    private class Run(val lpMax: Double, val lpOut: Double, val lpBias: Double, val stMax: Double, val stOut: Double, val stBias: Double, val stCover: Double)

    /**
     * [floor]: phone flat with true slope 0 (the hardest case for a slope, which cannot go
     * below 0); else upright on a wall leaning 0.5°. Errors are in degrees, after 2 s of settling.
     */
    private fun simulate(seed: Long, sigma: Double, rateHz: Double, floor: Boolean, tau: Double, seconds: Double = 30.0): Run {
        val rnd = Random(seed)
        val lean = Math.toRadians(0.5)
        val truth = if (floor) doubleArrayOf(0.0, 0.0, g) else doubleArrayOf(0.0, g * cos(lean), g * sin(lean))
        val trueDeg = if (floor) 0.0 else 0.5
        fun read(v: DoubleArray) = if (floor) Level.floorSlopeDeg(v[0], v[1], v[2]) else Level.onWall(v[0], v[1], v[2]).pitchDeg
        val lp = LowPass3(tau)
        val st = SteadyGravity()
        var lpMax = 0.0; var lpOut = 0; var lpSum = 0.0
        var stMax = 0.0; var stOut = 0; var stSum = 0.0; var stN = 0
        var n = 0
        val steps = (seconds * rateHz).toInt()
        for (i in 0 until steps) {
            val t = (i / rateHz * 1e9).toLong()
            val x = truth[0] + rnd.nextGaussian() * sigma
            val y = truth[1] + rnd.nextGaussian() * sigma
            val z = truth[2] + rnd.nextGaussian() * sigma
            val f = lp.update(x, y, z, t)
            st.add(x, y, z, t)
            if (i / rateHz < 2.0) continue
            n++
            val e = read(f) - trueDeg
            lpMax = max(lpMax, abs(e)); lpSum += e; if (abs(e) > 0.1) lpOut++
            st.steady()?.let { m ->
                val es = read(m) - trueDeg
                stMax = max(stMax, abs(es)); stSum += es; stN++; if (abs(es) > 0.1) stOut++
            }
        }
        return Run(lpMax, lpOut.toDouble() / n, lpSum / n, stMax, stOut.toDouble() / max(1, stN), stSum / max(1, stN), stN.toDouble() / n)
    }

    @Test
    fun stationaryPhoneReadsWithinATenthOfADegree() {
        val sb = StringBuilder("Stationary phone, simulated white noise; 20 runs of 30 s each; errors in degrees after 2 s.\n")
        sb.append("lp = low-pass alone (as before); steady = mean of the last still second (now used for recorded values)\n")
        for (floor in listOf(true, false)) for (rate in listOf(50.0, 200.0)) for (sigma in listOf(0.02, 0.05)) for (tau in listOf(0.12, 0.25)) {
            val runs = (0 until 20).map { simulate(it.toLong(), sigma, rate, floor, tau) }
            sb.append(String.format(Locale.ROOT,
                "%-5s %3.0f Hz sigma %.2f tau %.2f | lp: worst %.3f, time outside 0.1 %.1f%%, bias %+.3f | steady: worst %.3f, outside %.1f%%, bias %+.3f, available %.0f%%\n",
                if (floor) "floor" else "wall", rate, sigma, tau,
                runs.maxOf { it.lpMax }, 100 * runs.map { it.lpOut }.average(), runs.map { it.lpBias }.average(),
                runs.maxOf { it.stMax }, 100 * runs.map { it.stOut }.average(), runs.map { it.stBias }.average(), 100 * runs.map { it.stCover }.average()))
            // At the assumed noise the recorded value stays within 0.1° in every run.
            if (sigma == 0.02) assertTrue("steady worst ${runs.maxOf { it.stMax }}", runs.maxOf { it.stMax } < 0.1)
        }
        File("build/geo-bench").mkdirs()
        File("build/geo-bench/level-noise.txt").writeText(sb.toString())
        println(sb)
    }

    @Test
    fun steadyIsNullWhileThePhoneMoves() {
        val st = SteadyGravity()
        // A hand swaying 0.3 m/s^2 at 1 Hz: never steady.
        for (i in 0 until 200) {
            val t = i * 20_000_000L
            st.add(0.3 * sin(2 * Math.PI * i / 50.0), g, 0.0, t)
            if (i > 60) assertNull(st.steady())
        }
        // Still again: steady after the window refills with still samples.
        st.reset()
        for (i in 0 until 60) st.add(0.0, g, 0.0, i * 20_000_000L)
        val m = st.steady()
        assertNotNull(m)
        assertEquals(g, m!![1], 1e-9)
    }

    @Test
    fun slopeConversionIsTheTangent() {
        // 1 in 100 is 10 mm per metre, at atan(0.01) degrees.
        assertEquals(10.0, Level.mmPerMetre(Math.toDegrees(kotlin.math.atan(0.01))), 1e-9)
        assertEquals(0.0, Level.mmPerMetre(0.0), 0.0)
        assertEquals(-Level.mmPerMetre(0.3), Level.mmPerMetre(-0.3), 1e-12)
    }
}
