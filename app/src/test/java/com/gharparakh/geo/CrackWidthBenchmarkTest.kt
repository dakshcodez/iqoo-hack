package com.gharparakh.geo

import org.junit.Test
import java.util.Random

/**
 * Synthetic crack-width benchmark (see [CrackWidthBenchmark]). The default run is small so the
 * unit tests stay quick; set GEO_BENCH_N (for example 600) for the numbers logged in
 * docs/validation.md. The report is written to app/build/geo-bench/.
 */
class CrackWidthBenchmarkTest {
    private val n = System.getenv("GEO_BENCH_N")?.toIntOrNull() ?: 40

    /** The app's pipeline as CrackMeasureScreen runs it. */
    private fun appPipeline(s: CrackScene, rnd: Random): CrackWidthBenchmark.Trial {
        val found = if (s.reference == ScaleReference.MARKER_50) MarkerDetector.find(s.luma, s.w, s.h) else null
        val corners = found?.corners ?: s.corners.map { CrackWidthBenchmark.tap(it, rnd) }
        val a = CrackWidthBenchmark.tap(s.edgeA, rnd)
        val b = CrackWidthBenchmark.tap(s.edgeB, rnd)
        val scale = runCatching { PlaneScale(corners, s.reference) }.getOrNull()
        val cornerErr = s.corners.map { t -> corners.minOf { it.dist(t) } }.average()
        val crackPx = s.edgeA.dist(s.edgeB)
        if (scale == null) return CrackWidthBenchmark.Trial(s, found?.let { true } ?: if (s.reference == ScaleReference.MARKER_50) false else null, cornerErr, null, null, null, crackPx)
        val manual = CrackWidth.twoPoint(scale, a, b)
        val mid = Pt((a.x + b.x) / 2, (a.y + b.y) / 2)
        val auto = runCatching { AutoCrackWidth.measure(scale, mid, { x, y -> s.luma[y * s.w + x] }, s.w, s.h) }.getOrNull()?.max
        return CrackWidthBenchmark.Trial(
            s, if (s.reference == ScaleReference.MARKER_50) found != null else null, cornerErr, manual, auto, auto ?: manual, crackPx,
        )
    }

    @Test
    fun benchmark() {
        val trials = CrackWidthBenchmark.run(n, pipeline = ::appPipeline)
        CrackWidthBenchmark.write("app-n$n", CrackWidthBenchmark.report("app pipeline", trials))
    }
}
