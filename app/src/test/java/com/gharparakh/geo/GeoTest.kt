package com.gharparakh.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GeoTest {

    @Test
    fun rotationVectorGivesGravity() {
        // Identity: phone flat, screen up, so gravity reads +g on z.
        val flat = Level.gravityFromRotationVector(0.0, 0.0, 0.0)
        assertEquals(0.0, flat[0], 1e-9); assertEquals(0.0, flat[1], 1e-9); assertEquals(9.80665, flat[2], 1e-9)
        // 90 degrees about x: phone upright in portrait, gravity along +y.
        val h = sin(Math.PI / 4)
        val up = Level.gravityFromRotationVector(h, 0.0, 0.0, cos(Math.PI / 4))
        assertEquals(0.0, up[0], 1e-9); assertEquals(9.80665, up[1], 1e-9); assertEquals(0.0, up[2], 1e-9)
        // w left out is recovered from the unit norm, and the wall level then reads 0.
        val tilt = Level.onWall(up[0], up[1], up[2])
        assertEquals(0.0, tilt.rollDeg, 1e-6)
        val implicit = Level.gravityFromRotationVector(h, 0.0, 0.0)
        assertEquals(up[1], implicit[1], 1e-9)
    }
    private val g = 9.81

    @Test
    fun flatPhoneIsLevel() {
        val t = Level.flat(0.0, 0.0, g)
        assertEquals(0.0, t.pitchDeg, 1e-9)
        assertEquals(0.0, t.rollDeg, 1e-9)
    }

    @Test
    fun flatPhoneTiltedTwoDegrees() {
        val a = Math.toRadians(2.0)
        val t = Level.flat(0.0, g * sin(a), g * cos(a))
        assertEquals(2.0, t.pitchDeg, 1e-9)
    }

    @Test
    fun wallLeanInPortraitAndLandscape() {
        val a = Math.toRadians(1.5)
        // Portrait upright: gravity mostly along +y in the sensor frame's reading, slightly into z.
        val portrait = Level.onWall(0.0, g * cos(a), g * sin(a))
        assertEquals(1.5, portrait.pitchDeg, 1e-9)
        assertEquals(0.0, portrait.rollDeg, 1e-9)
        val landscape = Level.onWall(g * cos(a), 0.0, g * sin(a))
        assertEquals(1.5, landscape.pitchDeg, 1e-9)
        assertEquals(0.0, landscape.rollDeg, 1e-9)
        val rolled = Level.onWall(g * sin(Math.toRadians(3.0)), g * cos(Math.toRadians(3.0)), 0.0)
        assertEquals(3.0, rolled.rollDeg, 1e-9)
    }

    @Test
    fun slopeConversion() {
        assertEquals(17.455, Level.mmPerMetre(1.0), 1e-3)
    }

    @Test
    fun flatnessSpread() {
        val f = FlatnessCheck()
        assertNull(f.result())
        listOf(0.2, -0.1, 0.4).forEach(f::add)
        val r = f.result()!!
        assertEquals(0.5, r.spreadDeg, 1e-12)
        assertEquals(Level.mmPerMetre(0.5), r.spreadMmPerMetre, 1e-12)
    }

    @Test
    fun lowPassSettlesToTheInput() {
        val lp = LowPass3(0.1)
        lp.update(0.0, 0.0, 0.0, 0)
        var t = 0L
        repeat(200) { t += 5_000_000; lp.update(1.0, 2.0, 3.0, t) } // 1 s at 200 Hz = 10 time constants
        assertEquals(1.0, lp.value[0], 1e-3)
        assertEquals(3.0, lp.value[2], 1e-3)
    }

    @Test
    fun homographyMapsTheFourCornersAndInverts() {
        val src = listOf(Pt(10.0, 20.0), Pt(300.0, 40.0), Pt(320.0, 210.0), Pt(5.0, 190.0))
        val dst = listOf(Pt(0.0, 0.0), Pt(856.0, 0.0), Pt(856.0, 539.8), Pt(0.0, 539.8))
        val h = Homography.fromPoints(src, dst)
        src.zip(dst).forEach { (s, d) ->
            val m = h.map(s)
            assertEquals(d.x, m.x, 1e-6); assertEquals(d.y, m.y, 1e-6)
        }
        val back = h.inverse().map(Pt(428.0, 270.0))
        val again = h.map(back)
        assertEquals(428.0, again.x, 1e-6); assertEquals(270.0, again.y, 1e-6)
    }

    @Test
    fun cardScaleMeasuresKnownDistances() {
        // A card photographed head-on at 4 px per mm, so the card spans 342.4 x 215.92 px.
        val k = 4.0
        val corners = listOf(Pt(100.0, 100.0), Pt(100 + 85.6 * k, 100.0), Pt(100 + 85.6 * k, 100 + 53.98 * k), Pt(100.0, 100 + 53.98 * k))
        val s = PlaneScale(corners, ScaleReference.CARD_ID1)
        assertEquals(10.0, s.distanceMm(Pt(500.0, 300.0), Pt(540.0, 300.0)), 1e-9)
        val w = CrackWidth.twoPoint(s, Pt(500.0, 300.0), Pt(508.0, 300.0))
        assertEquals(2.0, w.valueMm, 1e-9)
        assertTrue(w.lowMm < 2.0 && w.highMm > 2.0)
    }

    @Test
    fun maskWidthOfAStripe() {
        // A 7 px wide vertical stripe at 10 px/mm is 0.7 mm wide.
        val w = 60; val h = 80
        val mask = BooleanArray(w * h) { (it % w) in 27..33 }
        val r = CrackWidth.fromMask(mask, w, h, pxPerMm = 10.0)
        assertNotNull(r)
        assertEquals(0.7, r!!.max.valueMm, 1e-9)
        assertEquals(0.7, r.median.valueMm, 0.11)
        assertTrue(r.max.lowMm < 0.7 && r.max.highMm > 0.7)
        assertNull(CrackWidth.fromMask(BooleanArray(w * h), w, h, 10.0))
    }

    @Test
    fun adaptiveMaskFindsADarkLine() {
        val w = 80; val h = 60
        val grey = FloatArray(w * h) { if ((it % w) in 38..41) 60f else 200f }
        grey[5 * w + 5] = 120f // speckle
        val mask = CrackMask.largestComponent(CrackMask.adaptive(grey, w, h), w, h)
        assertEquals(4 * h, mask.count { it })
    }

    @Test
    fun autoWidthOnASyntheticPhoto() {
        // Photo at 8 px/mm, head-on: a card in the corner and a 1.5 mm (12 px) dark vertical line.
        val k = 8.0
        val w = 1200; val h = 900
        val corners = listOf(Pt(50.0, 50.0), Pt(50 + 85.6 * k, 50.0), Pt(50 + 85.6 * k, 50 + 53.98 * k), Pt(50.0, 50 + 53.98 * k))
        val scale = PlaneScale(corners, ScaleReference.CARD_ID1)
        val luma = { x: Int, _: Int -> if (x in 900 until 912) 50f else 210f }
        val r = AutoCrackWidth.measure(scale, Pt(906.0, 600.0), luma, w, h)
        assertNotNull(r)
        assertEquals(1.5, r!!.max.valueMm, 0.15)
        assertTrue(r.max.lowMm < 1.5 && r.max.highMm > 1.5)
    }

    @Test
    fun edtIsExactOnASinglePoint() {
        val w = 9; val h = 9
        val mask = BooleanArray(w * h) { true }
        mask[4 * w + 4] = false
        val d = Edt.distanceToBackground(mask, w, h)
        assertEquals(0.0, d[4 * w + 4], 1e-12)
        assertEquals(5.0, d[(4 + 3) * w + (4 + 4)], 1e-9) // 3 rows down, 4 columns right: a 3-4-5 triangle
    }
}
