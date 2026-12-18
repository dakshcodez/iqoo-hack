package com.gharparakh.geo

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Synthetic crack-width benchmark (see [CrackWidthBenchmark]). The default run is small so the
 * unit tests stay quick; set GEO_BENCH_N (for example 600) for the numbers logged in
 * docs/validation.md. The report is written to app/build/geo-bench/. The pipeline before
 * crack-profile-v1 (mask and distance transform) was measured at commit 69e223c, which has the
 * same benchmark.
 */
class CrackWidthBenchmarkTest {
    private val n = System.getenv("GEO_BENCH_N")?.toIntOrNull() ?: 40

    private class Inputs(val found: MarkerDetector.Found?, val corners: List<Pt>, val a: Pt, val b: Pt)

    /** The user's taps (or the marker detector) as CrackMeasureScreen gets them. */
    private fun inputs(s: CrackScene, rnd: Random): Inputs {
        val found = if (s.reference == ScaleReference.MARKER_50) MarkerDetector.find(s.luma, s.w, s.h) else null
        val taps = s.corners.map { CrackWidthBenchmark.tap(it, rnd) }
        val a = CrackWidthBenchmark.tap(s.edgeA, rnd)
        val b = CrackWidthBenchmark.tap(s.edgeB, rnd)
        return Inputs(found, found?.corners ?: taps, a, b)
    }

    private fun trial(
        s: CrackScene, inp: Inputs, corners: List<Pt>, manual: WidthEstimate?, auto: WidthEstimate?, profile: CrackProfile.Result? = null,
    ) = CrackWidthBenchmark.Trial(
        s, if (s.reference == ScaleReference.MARKER_50) inp.found != null else null,
        s.corners.map { t -> corners.minOf { it.dist(t) } }.average(), manual, auto, auto ?: manual, s.edgeA.dist(s.edgeB), profile,
    )

    /** Corners refined on the edges, then cross-section profiles. */
    private fun profileV1(s: CrackScene, rnd: Random): CrackWidthBenchmark.Trial {
        val inp = inputs(s, rnd)
        val refined = EdgeRefine.refine(s.luma, s.w, s.h, inp.corners, if (inp.found != null) 4.0 else 12.0)
        val corners = refined?.corners ?: inp.corners
        val err = if (refined != null || inp.found != null) PlaneScale.DETECTED_CORNER_ERROR_PX else PlaneScale.TAPPED_CORNER_ERROR_PX
        val scale = runCatching { PlaneScale(corners, s.reference, cornerErrorPx = err) }.getOrNull() ?: return trial(s, inp, corners, null, null)
        val manual = CrackWidth.twoPoint(scale, inp.a, inp.b)
        val prof = CrackProfile.measure(scale, inp.a, inp.b, s.luma, s.w, s.h, refined?.blurPx)
        return trial(s, inp, corners, manual, prof?.estimate, prof)
    }

    @Test
    fun benchmark() {
        val trials = CrackWidthBenchmark.run(n, mapOf("profile-v1" to ::profileV1)).getValue("profile-v1")
        CrackWidthBenchmark.write("profile-v1-n$n", CrackWidthBenchmark.report("profile-v1", trials))
        // Regression guard on the default small run; the logged figures come from GEO_BENCH_N=600.
        val s = CrackWidthBenchmark.stats(trials) { it.app }
        assertTrue("failed ${s.failed} of ${s.n}", s.failed <= s.n / 20)
        assertTrue("coverage ${s.coverage}", s.coverage >= 0.85)
        assertTrue("median relative error ${s.medRel}", s.medRel <= 0.10)
    }

    /**
     * Fits the range constants of [CrackProfile.range] on one set of scenes and checks them on
     * another (different seed). Slow; runs only with GEO_CALIBRATE set.
     */
    @Test
    fun calibrateRange() {
        if (System.getenv("GEO_CALIBRATE") == null) return
        val fit = CrackWidthBenchmark.run(n, mapOf("p" to ::profileV1), seed = 777L).getValue("p").filter { it.profile != null }
        val held = CrackWidthBenchmark.run(n, mapOf("p" to ::profileV1), seed = 20261218L).getValue("p").filter { it.profile != null }
        fun eval(ts: List<CrackWidthBenchmark.Trial>, px: Double, bl: Double, rel: Double, nonPlanar: Double): Pair<Double, Double> {
            val r = ts.map { t ->
                val p = t.profile!!
                val e = CrackProfile.range(p.estimate.valueMm, p.fwhmMm, p.blurMm, p.mmPerPx, p.relScaleError, px, bl, rel, nonPlanar)
                (t.scene.widthMm >= e.lowMm && t.scene.widthMm <= e.highMm) to (e.highMm - e.lowMm) / t.scene.widthMm
            }
            return r.count { it.first }.toDouble() / r.size to r.map { it.second }.sorted()[r.size / 2]
        }
        val sb = StringBuilder("range calibration: fit ${fit.size} scenes (seed 777), held out ${held.size} (seed 20261218), non-planar allowance excluded\n")
        val grid = ArrayList<Triple<DoubleArray, Double, Double>>()
        for (px in listOf(0.2, 0.3, 0.4, 0.5, 0.6, 0.8, 1.0)) for (bl in listOf(0.0, 0.05, 0.1, 0.15, 0.2, 0.3)) for (rel in listOf(0.0, 0.02, 0.04, 0.06, 0.08)) {
            val (cov, wid) = eval(fit, px, bl, rel, 0.0)
            grid += Triple(doubleArrayOf(px, bl, rel), cov, wid)
        }
        val ok = grid.filter { it.second >= 0.90 }.sortedBy { it.third }.take(8)
        for ((k, cov, wid) in ok) {
            val (hc, hw) = eval(held, k[0], k[1], k[2], 0.0)
            val (hcp, _) = eval(held, k[0], k[1], k[2], CrackWidth.NON_PLANAR_FRACTION)
            sb.append(String.format(java.util.Locale.ROOT, "px %.2f blur %.2f rel %.2f: fit covered %.1f%% medRange %.2f | held out covered %.1f%% medRange %.2f, with non-planar %.1f%%\n",
                k[0], k[1], k[2], 100 * cov, wid, 100 * hc, hw, 100 * hcp))
            for ((lo, hi) in listOf(0.0 to 1.0, 1.0 to 2.0, 2.0 to 4.0, 4.0 to 1e9)) {
                val sub = held.filter { it.crackPx >= lo && it.crackPx < hi }
                if (sub.isNotEmpty()) sb.append(String.format(java.util.Locale.ROOT, "    held out crack %.0f-%s px: n %d covered %.1f%%\n", lo, if (hi > 1e8) "inf" else "%.0f".format(hi), sub.size, 100 * eval(sub, k[0], k[1], k[2], 0.0).first))
            }
        }
        CrackWidthBenchmark.write("calibration-n$n", sb.toString())
    }
}
