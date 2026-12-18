package com.gharparakh.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneContextTest {
    /** 100x100 mask: top 20 rows ceiling (6), left half below wall (1), right half below a sofa (24). */
    private fun room(): SurfaceMask {
        val w = 100; val h = 100
        val c = ByteArray(w * h) { i ->
            val x = i % w; val y = i / w
            when {
                y < 20 -> 6
                x < 50 -> 1
                else -> 24
            }.toByte()
        }
        return SurfaceMask(w, h, c)
    }

    @Test
    fun structuralFractionCountsWallsFloorsCeilings() {
        val m = room()
        assertEquals(1f, m.structuralFraction(NRect(0f, 0.3f, 0.4f, 0.9f)), 1e-6f)
        assertEquals(0f, m.structuralFraction(NRect(0.6f, 0.3f, 1f, 0.9f)), 1e-6f)
        assertEquals(0.5f, m.structuralFraction(NRect(0.25f, 0.3f, 0.75f, 0.9f)), 0.02f)
        assertEquals(SceneItem.CEILING, m.dominantStructure(NRect(0f, 0f, 1f, 0.15f)))
        assertNull(m.dominantStructure(NRect(0.6f, 0.5f, 1f, 1f)))
    }

    @Test
    fun gateDropsTilesOnFurnitureAndKeepsWallTiles() {
        val m = room()
        // 2x2 tiles: top-left is wall and ceiling, bottom-left all wall: kept. Bottom-right is all
        // sofa. Top-right is 40 % ceiling and 60 % sofa: enough structure, but the sofa share is
        // over MAX_NOT_SURFACE, so it is dropped too (it used to pass).
        val tiles = TileGrid(2, 0f).tiles(200, 200)
        val scores = FloatArray(tiles.size) { 0.9f }
        val gated = SurfaceFilter.gate(tiles, scores, m)
        for ((i, t) in tiles.withIndex()) {
            val expected = if (t.col == 1) 0f else 0.9f
            assertEquals("tile ${t.row},${t.col}", expected, gated[i], 0f)
        }
        // Without a mask nothing changes.
        assertTrue(SurfaceFilter.gate(tiles, scores, null) === scores)
    }

    @Test
    fun labelAddsTheSurfaceUnderEachDetection() {
        val d = Detection(NRect(0f, 0.4f, 0.3f, 0.8f), DefectClass.CRACK, 0.8f, "t")
        assertEquals(SceneItem.WALL, SurfaceFilter.label(listOf(d), room()).single().surface)
        assertNull(SurfaceFilter.label(listOf(d), null).single().surface)
    }

    @Test
    fun summaryPutsDetectedObjectsFirstThenLargestSurfaces() {
        val sink = SceneObject(SceneItem.SINK, "sink", 0.7f, NRect(0.1f, 0.5f, 0.3f, 0.7f))
        val s = SceneSummary.of(room(), listOf(sink))
        assertEquals(SceneItem.SINK, s.items.first())
        // Wall covers 40 %, sofa 40 %, ceiling 20 %.
        assertTrue(s.items.containsAll(listOf(SceneItem.WALL, SceneItem.SOFA, SceneItem.CEILING)))
        assertEquals(SceneItem.CEILING, s.items.last())
    }

    @Test
    fun cocoAndAdeTablesCoverTheBathroomAndKitchenBasics() {
        for (l in listOf("sink", "toilet", "refrigerator", "oven", "microwave")) assertTrue(l, l in SceneLabels.COCO)
        assertEquals(SceneItem.WALL, SceneLabels.ADE[1])
        assertEquals(SceneItem.FLOOR, SceneLabels.ADE[4])
        assertEquals(SceneItem.CEILING, SceneLabels.ADE[6])
        assertEquals(SceneItem.DOOR, SceneLabels.ADE[15])
    }

    @Test
    fun exposureFilterDropsBlownOutTiles() {
        val w = 120; val h = 120
        // Left half clipped white (a window), right half a mid-grey wall.
        val px = IntArray(w * h) { i -> if (i % w < 60) ArgbImage.argb(252, 252, 250) else ArgbImage.argb(150, 145, 140) }
        val img = ArgbImage(w, h, px)
        val tiles = TileGrid(2, 0f).tiles(w, h)
        val gated = ExposureFilter.gate(tiles, FloatArray(tiles.size) { 0.9f }, img)
        for ((i, t) in tiles.withIndex()) assertEquals(if (t.col == 0) 0f else 0.9f, gated[i], 0f)
    }

    @Test
    fun exposureFilterDropsTilesTooDarkOrTooBrightToJudge() {
        val w = 120; val h = 120
        // Top-left deep shadow, top-right pale glare that does not clip, bottom row a lit wall.
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            when {
                y < 60 && x < 60 -> ArgbImage.argb(25, 22, 20)
                y < 60 -> ArgbImage.argb(232, 232, 232)
                else -> ArgbImage.argb(150, 145, 140)
            }
        }
        val img = ArgbImage(w, h, px)
        val tiles = TileGrid(2, 0f).tiles(w, h)
        val gated = ExposureFilter.gate(tiles, FloatArray(tiles.size) { 0.9f }, img)
        for ((i, t) in tiles.withIndex()) assertEquals("tile ${t.row},${t.col}", if (t.row == 0) 0f else 0.9f, gated[i], 0f)
    }

    @Test
    fun gateDropsTilesThatAreHalfWindowEvenOnAWall() {
        val w = 100; val h = 100
        // Left 40 columns window (9), the rest wall (1).
        val m = SurfaceMask(w, h, ByteArray(w * h) { i -> if (i % w < 40) 9 else 1 })
        val tiles = TileGrid(2, 0f).tiles(200, 200)
        val gated = SurfaceFilter.gate(tiles, FloatArray(tiles.size) { 0.9f }, m)
        for ((i, t) in tiles.withIndex()) assertEquals(if (t.col == 0) 0f else 0.9f, gated[i], 0f)
    }

    /** One mask, top half [top] and bottom half [bottom], as ADE20K indices. */
    private fun halves(top: Int, bottom: Int) =
        SurfaceMask(100, 100, ByteArray(100 * 100) { i -> (if (i / 100 < 50) top else bottom).toByte() })

    private val wholeFrame = NRect(0f, 0f, 1f, 1f)
    private val topHalf = NRect(0f, 0f, 1f, 0.5f)
    private val bottomHalf = NRect(0f, 0.5f, 1f, 1f)

    @Test
    fun buildingAndSkySeenThroughAWindowAreNotWall() {
        // ADE20K 2 = building, 3 = sky: the view out of a window. Before, "building" counted as
        // wall, so a window showing the block opposite passed the surface gate.
        val m = halves(2, 3)
        assertEquals(0f, m.structuralFraction(wholeFrame), 0f)
        assertEquals(1f, m.notSurfaceFraction(wholeFrame), 0f)
        assertFalse(SurfaceFilter.judgeable(wholeFrame, m, DefectClass.CRACK))
        assertFalse(SurfaceFilter.judgeable(wholeFrame, m, DefectClass.POSSIBLE_DAMP))
        assertNull(SceneLabels.ADE[2])
    }

    @Test
    fun dampIsJudgedOnWallsAndCeilingsButNotFloors() {
        // A wooden floor (4) filling the frame: cracks may be judged there, damp may not.
        val floor = halves(4, 4)
        assertTrue(SurfaceFilter.judgeable(wholeFrame, floor, DefectClass.CRACK))
        assertFalse(SurfaceFilter.judgeable(wholeFrame, floor, DefectClass.POSSIBLE_DAMP))
        val wallAndCeiling = halves(6, 1)
        assertTrue(SurfaceFilter.judgeable(wholeFrame, wallAndCeiling, DefectClass.POSSIBLE_DAMP))
        // Wall over floor: the wall half is judged for damp, the floor half is not.
        val tiles = TileGrid(1, 0f).tiles(100, 200) // two 100 px tiles, one above the other
        assertEquals(2, tiles.size)
        val m = halves(1, 4)
        val damp = SurfaceFilter.gate(tiles, floatArrayOf(0.9f, 0.9f), m, DefectClass.POSSIBLE_DAMP)
        assertEquals(0.9f, damp[0], 0f)
        assertEquals(0f, damp[1], 0f)
        val crack = SurfaceFilter.gate(tiles, floatArrayOf(0.9f, 0.9f), m, DefectClass.CRACK)
        assertEquals(0.9f, crack[1], 0f)
    }

    @Test
    fun doorsRugsAndOtherNamedThingsCountAgainstATile() {
        for (idx in listOf(9, 15, 8, 11, 19, 28, 29, 23)) {
            assertTrue("ADE $idx should not be a surface", SceneLabels.NOT_SURFACE[idx])
        }
        for (idx in listOf(0, 1, 4, 6)) assertFalse("ADE $idx", SceneLabels.NOT_SURFACE[idx])
        // A wall tile that is half door is dropped; a wall tile that is half unlabelled is kept,
        // because skirting and switchboards often come out as "other".
        val tile = TileGrid(1, 0f).tiles(100, 100)
        assertEquals(0f, SurfaceFilter.gate(tile, floatArrayOf(0.9f), halves(1, 15))[0], 0f)
        assertEquals(0.9f, SurfaceFilter.gate(tile, floatArrayOf(0.9f), halves(1, 0))[0], 0f)
    }

    @Test
    fun keepDropsHeuristicDampOnAFloorAndKeepsItOnAWall() {
        val m = halves(1, 4)
        val onWall = Detection(topHalf, DefectClass.POSSIBLE_DAMP, 0.4f, DampHeuristic.SOURCE)
        val onFloor = Detection(bottomHalf, DefectClass.POSSIBLE_DAMP, 0.4f, DampHeuristic.SOURCE)
        assertEquals(listOf(onWall), SurfaceFilter.keep(listOf(onWall, onFloor), m))
        assertEquals(2, SurfaceFilter.keep(listOf(onWall, onFloor), null).size)
    }

    @Test
    fun sceneGateWaitsForAFreshMaskAndIsOffWithoutASegmenter() {
        assertEquals(SceneGate.Mode.OFF, SceneGate.mode(segmenterOn = false, maskAgeMs = null, sceneIntervalMs = 1000))
        assertEquals(SceneGate.Mode.WAITING, SceneGate.mode(true, null, 1000))
        assertEquals(SceneGate.Mode.GATED, SceneGate.mode(true, 900, 1000))
        assertEquals(SceneGate.Mode.GATED, SceneGate.mode(true, 3000, 1000))
        assertEquals(SceneGate.Mode.WAITING, SceneGate.mode(true, 3001, 1000))
        // A short interval never makes the limit shorter than MIN_MAX_AGE_MS.
        assertEquals(SceneGate.MIN_MAX_AGE_MS, SceneGate.maxAgeMs(100))
    }

    @Test
    fun flakingIsJudgedOnWallsAndCeilingsOnly() {
        assertEquals(SurfaceFilter.surfacesFor(DefectClass.POSSIBLE_DAMP), SurfaceFilter.surfacesFor(DefectClass.POSSIBLE_FLAKING))
        assertFalse(SceneItem.FLOOR in SurfaceFilter.surfacesFor(DefectClass.POSSIBLE_FLAKING))
    }

    @Test
    fun aBigWeakBoxOnAWallIsOverruledButARealChairIsKept() {
        // Whole frame is wall in the mask.
        val wall = SurfaceMask(10, 10, ByteArray(100) { 1 })
        val fakeBed = SceneObject(SceneItem.BED, "bed", 0.6f, NRect(0f, 0f, 0.9f, 0.9f))
        val weak = SceneObject(SceneItem.CHAIR, "chair", 0.5f, NRect(0.4f, 0.4f, 0.6f, 0.6f))
        val chair = SceneObject(SceneItem.CHAIR, "chair", 0.7f, NRect(0.4f, 0.4f, 0.6f, 0.6f))
        val s = SceneSummary.of(wall, listOf(fakeBed, weak, chair))
        assertEquals(listOf(chair), s.objects)
        assertEquals(listOf(SceneItem.CHAIR, SceneItem.WALL), s.items)
    }

    @Test
    fun aFewSegmenterPixelsOfTableOnAWallAreNotListed() {
        val classes = ByteArray(100) { 1 }
        for (i in 0 until 4) classes[i] = 16 // 4 % table
        assertEquals(listOf(SceneItem.WALL), SurfaceMask(10, 10, classes).items())
    }

    @Test
    fun bagsAndSpecificFurnitureHaveTheirOwnItems() {
        for (l in listOf("backpack", "handbag", "suitcase")) assertEquals(SceneItem.BAG, SceneLabels.COCO[l])
        assertEquals(SceneItem.CHAIR, SceneLabels.COCO["chair"])
        assertEquals(SceneItem.TABLE, SceneLabels.COCO["dining table"])
        assertEquals(SceneItem.BED, SceneLabels.ADE[8])
        assertEquals(SceneItem.SOFA, SceneLabels.ADE[24])
    }

    @Test
    fun pointingDownTurnsAPlainWallReadingIntoFloor() {
        val classes = ByteArray(100) { 1 }
        for (i in 0 until 10) classes[i] = 15 // a door stays a door
        val m = SurfaceMask(10, 10, classes)
        assertEquals(SceneItem.FLOOR, TiltPrior.apply(m, 70f).items().first())
        assertEquals(SceneItem.CEILING, TiltPrior.apply(m, -70f).items().first())
        assertEquals(SceneItem.WALL, TiltPrior.apply(m, 10f).items().first())
        assertTrue(SceneItem.DOOR in TiltPrior.apply(m, 70f).items())
    }

    @Test
    fun tiltFromGravity() {
        assertEquals(90f, TiltPrior.downDegrees(0f, 0f, 9.8f)!!, 0.5f)
        assertEquals(0f, TiltPrior.downDegrees(0f, 9.8f, 0f)!!, 0.5f)
        assertEquals(-90f, TiltPrior.downDegrees(0f, 0f, -9.8f)!!, 0.5f)
    }

    @Test
    fun roomCodesMapToRoomKinds() {
        assertEquals(RoomKind.BALCONY, RoomKind.fromCode("BAL"))
        assertEquals(RoomKind.BATHROOM, RoomKind.fromCode("BA1"))
        assertEquals(RoomKind.BEDROOM, RoomKind.fromCode("BR2"))
        assertEquals(RoomKind.KITCHEN, RoomKind.fromCode("KIT"))
        assertEquals(RoomKind.LIVING, RoomKind.fromCode("LIV"))
        assertNull(RoomKind.fromCode("XYZ"))
    }

    @Test
    fun aWeakBedInABathroomIsDroppedButASureToiletIsFirst() {
        val bed = SceneObject(SceneItem.BED, "bed", 0.6f, NRect(0.1f, 0.1f, 0.3f, 0.3f))
        val toilet = SceneObject(SceneItem.TOILET, "toilet", 0.7f, NRect(0.5f, 0.5f, 0.7f, 0.7f))
        val s = RoomPrior.apply(SceneSummary(listOf(SceneItem.BED, SceneItem.TOILET, SceneItem.WALL), listOf(bed, toilet)), RoomKind.BATHROOM)
        assertEquals(listOf(toilet), s.objects)
        assertEquals(listOf(SceneItem.TOILET, SceneItem.WALL), s.items)
        // No room: unchanged.
        val raw = SceneSummary(listOf(SceneItem.BED), listOf(bed))
        assertTrue(RoomPrior.apply(raw, null) === raw)
    }
}
