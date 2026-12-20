package com.gharparakh.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ReversalCalibrationTest {
    /** Gravity a flat phone senses on a surface tilted [pitch]/[roll] degrees, with the phone turned [turnDeg] about vertical. */
    private fun sensed(pitch: Double, roll: Double, turnDeg: Double, bias: LevelBias): Tilt {
        val p = Math.toRadians(pitch)
        val r = Math.toRadians(roll)
        // Surface slope vector in world x/y, then expressed in the phone's frame after the turn.
        val gxW = -sin(r)
        val gyW = sin(p)
        val t = Math.toRadians(turnDeg)
        val gx = gxW * cos(t) + gyW * sin(t)
        val gy = -gxW * sin(t) + gyW * cos(t)
        val gz = kotlin.math.sqrt(maxOf(0.0, 1.0 - gx * gx - gy * gy))
        val true_ = Level.flat(gx, gy, gz)
        return Tilt(true_.pitchDeg + bias.pitchDeg, true_.rollDeg + bias.rollDeg)
    }

    @Test
    fun flipTestRecoversBiasAndTrueTilt() {
        val bias = LevelBias(0.42, -0.31)
        val a = sensed(1.2, 0.7, 0.0, bias)
        val b = sensed(1.2, 0.7, 180.0, bias)
        val found = ReversalCalibration.bias(a, b)
        assertEquals(0.42, found.pitchDeg, 1e-3)
        assertEquals(-0.31, found.rollDeg, 1e-3)
        val corrected = ReversalCalibration.correct(a, found)
        assertEquals(1.2, corrected.pitchDeg, 0.01)
        assertEquals(0.7, corrected.rollDeg, 0.01)
        assertTrue(ReversalCalibration.plausible(found))
    }

    @Test
    fun slopeMatchesGravityFormulaForSmallTilts() {
        for ((gx, gy) in listOf(0.0 to 0.05, 0.03 to 0.04, -0.1 to 0.12, 0.17 to 0.0)) {
            val gz = kotlin.math.sqrt(1 - gx * gx - gy * gy)
            val fromAxes = ReversalCalibration.slopeDeg(Level.flat(gx, gy, gz))
            assertEquals(Level.floorSlopeDeg(gx, gy, gz), fromAxes, 1e-9)
        }
    }

    @Test
    fun implausibleBiasIsRejected() {
        assertFalse(ReversalCalibration.plausible(LevelBias(4.0, 0.0)))
    }

    @Test
    fun repeatedReadingsGiveMeanSdAndRange() {
        val r = RepeatedReadings(capacity = 3)
        assertNull(r.stats())
        listOf(9.0, 1.0, 2.0, 3.0).forEach(r::add) // the first falls out
        val s = r.stats()!!
        assertEquals(3, s.count)
        assertEquals(2.0, s.mean, 1e-9)
        assertEquals(1.0, s.sd, 1e-9)
        assertEquals(1.0, s.min, 0.0)
        assertEquals(3.0, s.max, 0.0)
    }
}
