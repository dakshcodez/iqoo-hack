package com.gharparakh.vision

import org.junit.Assert.assertEquals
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
        // 2x2 tiles: left ones are wall and ceiling; bottom-right is all sofa; top-right is 40 %
        // ceiling, right at MIN_STRUCTURAL, so it is kept.
        val tiles = TileGrid(2, 0f).tiles(200, 200)
        val scores = FloatArray(tiles.size) { 0.9f }
        val gated = SurfaceFilter.gate(tiles, scores, m)
        for ((i, t) in tiles.withIndex()) {
            val expected = if (t.col == 1 && t.row == 1) 0f else 0.9f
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
        // Wall covers 40 %, sofa (furniture) 40 %, ceiling 20 %.
        assertTrue(s.items.containsAll(listOf(SceneItem.WALL, SceneItem.FURNITURE, SceneItem.CEILING)))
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
    fun gateDropsTilesThatAreHalfWindowEvenOnAWall() {
        val w = 100; val h = 100
        // Left 40 columns window (9), the rest wall (1).
        val m = SurfaceMask(w, h, ByteArray(w * h) { i -> if (i % w < 40) 9 else 1 })
        val tiles = TileGrid(2, 0f).tiles(200, 200)
        val gated = SurfaceFilter.gate(tiles, FloatArray(tiles.size) { 0.9f }, m)
        for ((i, t) in tiles.withIndex()) assertEquals(if (t.col == 0) 0f else 0.9f, gated[i], 0f)
    }
}
