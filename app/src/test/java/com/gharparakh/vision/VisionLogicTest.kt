package com.gharparakh.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VisionLogicTest {

    @Test
    fun tilesCoverTheFrameAndStaySquare() {
        val tiles = TileGrid(tilesAcross = 3, overlap = 0.25f).tiles(640, 480)
        assertTrue(tiles.isNotEmpty())
        val size = tiles.first().size
        tiles.forEach {
            assertEquals(size, it.size)
            assertTrue(it.x >= 0 && it.y >= 0 && it.x + it.size <= 640 && it.y + it.size <= 480)
        }
        assertEquals(0, tiles.minOf { it.x }); assertEquals(640, tiles.maxOf { it.x + it.size })
        assertEquals(0, tiles.minOf { it.y }); assertEquals(480, tiles.maxOf { it.y + it.size })
        assertEquals(3, tiles.map { it.row }.distinct().size)
    }

    @Test
    fun singleTileWhenFrameIsSmall() {
        val tiles = TileGrid(tilesAcross = 1).tiles(100, 100)
        assertEquals(1, tiles.size)
        assertEquals(NRect(0f, 0f, 1f, 1f), tiles[0].box)
    }

    @Test
    fun touchingPositiveTilesMergeIntoOneBox() {
        val tiles = TileGrid(3, 0.25f).tiles(480, 480) // 3 x 3
        val scores = FloatArray(tiles.size)
        scores[0] = 0.9f; scores[1] = 0.7f // top-left pair
        scores[8] = 0.6f // bottom-right, separate
        val dets = TileMerger.merge(tiles, scores, 0.5f, DefectClass.CRACK, "t")
        assertEquals(2, dets.size)
        val big = dets.maxByOrNull { it.box.area }!!
        assertEquals(0.9f, big.score, 1e-6f)
        assertEquals(tiles[0].box.union(tiles[1].box), big.box)
    }

    @Test
    fun smootherNeedsConsecutiveFramesThenHolds() {
        val s = TemporalSmoother(confirmFrames = 3, holdFrames = 2)
        val d = Detection(NRect(0.1f, 0.1f, 0.4f, 0.4f), DefectClass.CRACK, 0.8f, "t")
        assertTrue(s.update(listOf(d)).isEmpty())
        assertTrue(s.update(listOf(d)).isEmpty())
        assertEquals(1, s.update(listOf(d)).size)
        assertEquals(1, s.update(emptyList()).size) // held
        assertEquals(1, s.update(emptyList()).size) // held
        assertTrue(s.update(emptyList()).isEmpty()) // dropped
    }

    @Test
    fun smootherResetsAFlickeringDetection() {
        val s = TemporalSmoother(confirmFrames = 3)
        val d = Detection(NRect(0.1f, 0.1f, 0.4f, 0.4f), DefectClass.CRACK, 0.8f, "t")
        s.update(listOf(d)); s.update(listOf(d)); s.update(emptyList())
        assertTrue(s.update(listOf(d)).isEmpty())
    }

    @Test
    fun blurMeterPrefersSharpImages() {
        val r = Random(3)
        val sharp = ArgbImage(64, 64, IntArray(64 * 64) { val v = if (r.nextBoolean()) 230 else 20; ArgbImage.argb(v, v, v) })
        val flat = ArgbImage(64, 64, IntArray(64 * 64) { ArgbImage.argb(128, 128, 128) })
        assertTrue(BlurMeter.laplacianVariance(sharp) > 1000 * (BlurMeter.laplacianVariance(flat) + 1))
    }

    @Test
    fun dampHeuristicFindsADarkWarmPatchOnAPlainWall() {
        val w = 240; val h = 240
        val px = IntArray(w * h) { ArgbImage.argb(225, 222, 215) }
        for (y in 80 until 160) for (x in 60 until 150) px[y * w + x] = ArgbImage.argb(160, 145, 120)
        val dets = DampHeuristic().detect(ArgbImage(w, h, px))
        assertEquals(1, dets.size)
        val d = dets[0]
        assertEquals(DefectClass.POSSIBLE_DAMP, d.cls)
        assertTrue(d.score <= DampHeuristic.MAX_SCORE)
        assertTrue(d.box.iou(NRect(60f / w, 80f / h, 150f / w, 160f / h)) > 0.6f)
    }

    @Test
    fun dampHeuristicIgnoresPlainWallsAndBlueObjects() {
        val w = 240; val h = 240
        val plain = IntArray(w * h) { ArgbImage.argb(225, 222, 215) }
        assertTrue(DampHeuristic().detect(ArgbImage(w, h, plain)).isEmpty())
        val blue = plain.copyOf()
        for (y in 80 until 160) for (x in 60 until 150) blue[y * w + x] = ArgbImage.argb(60, 90, 170)
        assertTrue(DampHeuristic().detect(ArgbImage(w, h, blue)).isEmpty())
    }

    @Test
    fun dampOverMostOfTheJudgedViewIsTheWallNotAPatch() {
        val n = 12
        // Every judged tile "damp": a plain wall under indoor light, as on the Galaxy F34.
        assertTrue(TileMerger.isWholeViewDamp(FloatArray(n) { 0.95f }, 0.7f, judged = n))
        // A patch over 3 of 12 tiles, with clean wall around it, is still a patch.
        assertFalse(TileMerger.isWholeViewDamp(FloatArray(n) { if (it < 3) 0.9f else 0.2f }, 0.7f, judged = n))
        // Half the view is a window (not judged, score 0) and the rest all damp: still the whole wall.
        assertTrue(TileMerger.isWholeViewDamp(FloatArray(n) { if (it < 6) 0.9f else 0f }, 0.7f, judged = 6))
        // Nothing judged: nothing to say.
        assertFalse(TileMerger.isWholeViewDamp(FloatArray(n), 0.7f, judged = 0))
    }

    @Test
    fun busyTextureGivesNoCrackBoxes() {
        val tiles = TileGrid(3).tiles(640, 480)
        val scores = FloatArray(tiles.size) { if (it < tiles.size * 3 / 4) 0.99f else 0.1f }
        assertTrue(TileMerger.isBusyTexture(scores, 0.6f))
        assertTrue(TileMerger.merge(tiles, scores, 0.6f, DefectClass.CRACK, "t").isEmpty())
        // One crack across a couple of tiles is still reported.
        val few = FloatArray(tiles.size) { if (it < 2) 0.9f else 0.1f }
        assertTrue(TileMerger.merge(tiles, few, 0.6f, DefectClass.CRACK, "t").isNotEmpty())
        // A damp patch may cover most of the frame: with dropBusy = false it becomes one box.
        val wet = TileMerger.merge(tiles, scores, 0.6f, DefectClass.POSSIBLE_DAMP, "t", dropBusy = false)
        assertEquals(1, wet.size)
    }

    @Test
    fun dampHeuristicIgnoresFurnitureAmongClutterAndPatchesAtTheEdge() {
        val w = 240; val h = 240
        val rnd = java.util.Random(3)
        // Brown cupboard surrounded by busy, varied clutter rather than plain wall.
        val busy = IntArray(w * h) { val v = 60 + rnd.nextInt(170); ArgbImage.argb(v, v, v) }
        for (y in 80 until 160) for (x in 60 until 150) busy[y * w + x] = ArgbImage.argb(160, 145, 120)
        assertTrue(DampHeuristic().detect(ArgbImage(w, h, busy)).isEmpty())
        // Same brown patch on a plain wall but cut off by the frame edge.
        val edge = IntArray(w * h) { ArgbImage.argb(225, 222, 215) }
        for (y in 80 until 160) for (x in 0 until 90) edge[y * w + x] = ArgbImage.argb(160, 145, 120)
        assertTrue(DampHeuristic().detect(ArgbImage(w, h, edge)).isEmpty())
    }
}
