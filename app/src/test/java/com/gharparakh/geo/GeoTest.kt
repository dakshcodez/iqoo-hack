package com.gharparakh.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class GeoTest {

    /** Grey wall with noise, a thin dark crack, and optionally a black square seen in perspective. */
    private fun scene(w: Int, h: Int, square: List<Pt>?, crack: Boolean): FloatArray {
        val rnd = java.util.Random(7)
        val img = FloatArray(w * h) { 175f + rnd.nextGaussian().toFloat() * 6f }
        if (crack) for (x in 40 until w - 40) {
            val y = (h * 0.8 + 12 * sin(x / 40.0)).toInt()
            for (dy in 0..2) img[(y + dy) * w + x] = 60f
        }
        if (square != null) {
            // Fill pixels inside the convex quad (same-side test on all four edges).
            for (y in 0 until h) for (x in 0 until w) {
                val px = x + 0.5; val py = y + 0.5
                var inside = true
                for (i in 0 until 4) {
                    val a = square[i]; val b = square[(i + 1) % 4]
                    if ((b.x - a.x) * (py - a.y) - (b.y - a.y) * (px - a.x) < 0) { inside = false; break }
                }
                if (inside) img[y * w + x] = 25f + rnd.nextGaussian().toFloat() * 4f
            }
        }
        return img
    }

    @Test
    fun markerDetectorFindsARotatedSquareInPerspective() {
        val w = 1600; val h = 1200
        // Clockwise on screen, rotated about 20 degrees with mild perspective.
        val truth = listOf(Pt(700.0, 380.0), Pt(980.0, 470.0), Pt(905.0, 760.0), Pt(610.0, 665.0))
        val found = MarkerDetector.find(scene(w, h, truth, crack = true), w, h)
        assertNotNull(found)
        found!!.corners.zip(truth).forEach { (c, t) -> assertTrue("corner $c vs $t", c.dist(t) < 3.0) }
        assertTrue(found.fill > 0.9)
        // The detected corners give the right scale: 50 mm square, measured across its diagonal.
        val s = PlaneScale(found.corners, ScaleReference.MARKER_50)
        assertEquals(50.0 * sqrt(2.0), s.distanceMm(found.corners[0], found.corners[2]), 0.5)
    }

    @Test
    fun markerDetectorIgnoresCracksAndBlankWalls() {
        val w = 1200; val h = 900
        assertNull(MarkerDetector.find(scene(w, h, null, crack = true), w, h))
        assertNull(MarkerDetector.find(scene(w, h, null, crack = false), w, h))
    }

    @Test
    fun markerCornersAreOrderedTopLeftClockwise() {
        val shuffled = listOf(Pt(10.0, 90.0), Pt(90.0, 10.0), Pt(10.0, 10.0), Pt(90.0, 90.0))
        assertEquals(listOf(Pt(10.0, 10.0), Pt(90.0, 10.0), Pt(90.0, 90.0), Pt(10.0, 90.0)), MarkerDetector.order(shuffled))
    }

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
    fun floorSlopeCombinesBothAxes() {
        // Tilted 3 degrees about each axis at once, the floor slopes about 4.24 degrees, not 3.
        val a = Math.toRadians(3.0)
        val gx = -g * sin(a); val gy = g * sin(a); val gz = sqrt(g * g - gx * gx - gy * gy)
        val expected = Math.toDegrees(kotlin.math.acos(gz / g))
        assertEquals(expected, Level.floorSlopeDeg(gx, gy, gz), 1e-9)
        assertEquals(0.0, Level.floorSlopeDeg(0.0, 0.0, g), 1e-9)
        assertEquals(2.0, Level.floorSlopeDeg(0.0, g * sin(Math.toRadians(2.0)), g * cos(Math.toRadians(2.0))), 1e-9)
    }

    @Test
    fun rateMeterIgnoresTheTimeTheSensorWasStopped() {
        val m = RateMeter()
        var t = 0L
        repeat(120) { m.onEvent(t); t += 20_000_000L } // 50 Hz for 2.4 s
        assertEquals(50.0, m.rateHz, 1.0)
        m.reset()
        t += 10_000_000_000L // stopped for 10 s while the app was in the background
        repeat(60) { m.onEvent(t); t += 20_000_000L }
        assertEquals(50.0, m.rateHz, 1.0)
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

    private fun <T> permutations(xs: List<T>): List<List<T>> =
        if (xs.size <= 1) listOf(xs) else xs.flatMap { x -> permutations(xs - x).map { listOf(x) + it } }

    @Test
    fun cardScaleIgnoresTapOrderAndCardOrientation() {
        val k = 4.0
        val landscape = listOf(Pt(100.0, 100.0), Pt(100 + 85.6 * k, 100.0), Pt(100 + 85.6 * k, 100 + 53.98 * k), Pt(100.0, 100 + 53.98 * k))
        // The same card held upright on the wall: 53.98 mm across, 85.6 mm down.
        val portrait = listOf(Pt(100.0, 100.0), Pt(100 + 53.98 * k, 100.0), Pt(100 + 53.98 * k, 100 + 85.6 * k), Pt(100.0, 100 + 85.6 * k))
        for (card in listOf(landscape, portrait)) for (taps in permutations(card)) {
            val s = PlaneScale(taps, ScaleReference.CARD_ID1)
            // 10 mm horizontally and 10 mm vertically, whatever the order of the taps.
            assertEquals(10.0, s.distanceMm(Pt(150.0, 150.0), Pt(190.0, 150.0)), 1e-6)
            assertEquals(10.0, s.distanceMm(Pt(150.0, 150.0), Pt(150.0, 190.0)), 1e-6)
        }
    }

    @Test
    fun cardScaleAlongATiltedPortraitCard() {
        // A portrait card rotated by 20 degrees, tapped starting from the bottom corner.
        val k = 5.0; val a = Math.toRadians(20.0)
        fun p(x: Double, y: Double) = Pt(400 + x * cos(a) - y * sin(a), 300 + x * sin(a) + y * cos(a))
        val card = listOf(p(0.0, 0.0), p(53.98 * k, 0.0), p(53.98 * k, 85.6 * k), p(0.0, 85.6 * k))
        val s = PlaneScale(listOf(card[2], card[0], card[3], card[1]), ScaleReference.CARD_ID1)
        assertEquals(85.6, s.distanceMm(card[0], card[3]), 1e-6)
        assertEquals(53.98, s.distanceMm(card[0], card[1]), 1e-6)
    }

    @Test
    fun cardScaleRejectsOutlinesThatAreNotACard() {
        fun bad(vararg xy: Double) = assertThrows(IllegalArgumentException::class.java) {
            PlaneScale(xy.toList().chunked(2).map { Pt(it[0], it[1]) }, ScaleReference.CARD_ID1)
        }
        bad(0.0, 0.0, 400.0, 0.0, 200.0, 40.0, 200.0, 300.0) // one corner inside the others: concave
        bad(0.0, 0.0, 400.0, 0.0, 800.0, 1.0, 300.0, 300.0) // three corners nearly in a line
        bad(0.0, 0.0, 4.0, 0.0, 4.0, 3.0, 0.0, 3.0) // a few pixels across: scale error over 50 %
        bad(0.0, 0.0, 0.0, 0.0, 400.0, 250.0, 0.0, 250.0) // two taps on the same corner
    }

    /** Head-on photo at [k] px per mm: a card in the corner and a dark vertical crack [crackMm] wide at x = 900 px, blurred. */
    private fun cardAndCrack(k: Double, crackMm: Double, blur: Double): Triple<FloatArray, List<Pt>, Int> {
        val w = 1200; val h = 900
        val corners = listOf(Pt(50.0, 50.0), Pt(50 + 85.6 * k, 50.0), Pt(50 + 85.6 * k, 50 + 53.98 * k), Pt(50.0, 50 + 53.98 * k))
        val img = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            // Coverage of the pixel [x, x+1) by the crack and by the card, for exact edges.
            fun cover(a: Double, b: Double, p: Int) = (kotlin.math.min(b, p + 1.0) - kotlin.math.max(a, p.toDouble())).coerceIn(0.0, 1.0)
            val crack = cover(900.0, 900 + crackMm * k, x)
            val card = cover(50.0, 50 + 85.6 * k, x) * cover(50.0, 50 + 53.98 * k, y)
            img[y * w + x] = (200 - 150 * crack - 120 * card).toFloat()
        }
        return Triple(CrackScene.gaussianBlur(img, w, h, blur), corners, w)
    }

    @Test
    fun profileWidthOnASyntheticPhoto() {
        for (crackMm in listOf(0.6, 1.5, 3.0)) {
            val (luma, corners, w) = cardAndCrack(8.0, crackMm, 1.0)
            val refined = EdgeRefine.refine(luma, w, 900, corners.map { Pt(it.x + 5, it.y - 4) })
            assertNotNull(refined)
            refined!!.corners.zip(corners).forEach { (c, t) -> assertTrue("corner $c vs $t", c.dist(t) < 0.3) }
            assertEquals(1.0, refined.blurPx, 0.2)
            val scale = PlaneScale(refined.corners, ScaleReference.CARD_ID1)
            val mid = 900 + crackMm * 4
            val r = CrackProfile.measure(scale, Pt(mid - 6, 600.0), Pt(mid + 6, 603.0), luma, w, 900, refined.blurPx)
            assertNotNull(r)
            assertEquals(crackMm, r!!.estimate.valueMm, 0.06 * crackMm)
            assertTrue(r.estimate.lowMm < crackMm && r.estimate.highMm > crackMm)
            assertTrue(r.sections >= 3)
        }
    }

    @Test
    fun profileFindsNothingOnABlankWall() {
        val (_, corners, _) = cardAndCrack(8.0, 1.0, 1.0)
        val w = 1200; val h = 900
        val rnd = java.util.Random(3)
        val blank = FloatArray(w * h) { 190f + rnd.nextGaussian().toFloat() * 2f }
        assertNull(CrackProfile.measure(PlaneScale(corners, ScaleReference.CARD_ID1), Pt(900.0, 600.0), Pt(910.0, 600.0), blank, w, h, 1.0))
    }

    @Test
    fun blurCorrectionInvertsTheBlurredWidth() {
        assertEquals(2.3548, CrackProfile.fwhmOf(0.0, 1.0), 1e-3)
        for (wd in listOf(0.3, 1.0, 2.0, 5.0)) assertEquals(wd, CrackProfile.deblur(CrackProfile.fwhmOf(wd, 0.8), 0.8), 1e-6)
        // Much wider than the blur: the FWHM is the width.
        assertEquals(10.0, CrackProfile.fwhmOf(10.0, 0.5), 1e-3)
        // No wider than the blur alone: nothing left to measure.
        assertEquals(0.0, CrackProfile.deblur(2.0, 1.0), 0.0)
    }

    @Test
    fun rangeWidensNearTheResolutionLimit() {
        val wide = CrackProfile.range(3.0, CrackProfile.fwhmOf(3.0, 0.2), 0.2, 0.1, 0.01)
        val thin = CrackProfile.range(0.15, CrackProfile.fwhmOf(0.15, 0.2), 0.2, 0.1, 0.01)
        assertTrue((wide.highMm - wide.lowMm) / 3.0 < 0.3)
        assertTrue((thin.highMm - thin.lowMm) / 0.15 > 1.0)
        assertTrue(thin.lowMm <= 0.15 && thin.highMm >= 0.15)
    }

    @Test
    fun edgeRefineRejectsAnOutlineWithNoEdgesUnderIt() {
        val w = 600; val h = 400
        val flat = FloatArray(w * h) { 150f }
        assertNull(EdgeRefine.refine(flat, w, h, listOf(Pt(100.0, 100.0), Pt(400.0, 100.0), Pt(400.0, 300.0), Pt(100.0, 300.0))))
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
