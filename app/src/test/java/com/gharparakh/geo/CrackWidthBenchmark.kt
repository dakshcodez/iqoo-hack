package com.gharparakh.geo

import java.io.File
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Runs the app's crack-width pipeline on [CrackScene]s and summarises the error, whether the
 * true width fell inside the reported range, and how often it failed, by true width, by how
 * many photo pixels the crack spans, by tilt and by the reference's size in the photo.
 *
 * Synthetic only: the scene model (texture, blur, noise, JPEG, tap error) is ours, so these
 * numbers show what changed between versions of the pipeline, not accuracy on real walls.
 */
object CrackWidthBenchmark {

    /** One trial's result. Estimates are null when that path failed. */
    data class Trial(
        val scene: CrackScene,
        val found: Boolean?,
        val cornerErrPx: Double?,
        val manual: WidthEstimate?,
        val auto: WidthEstimate?,
        /** What the app saves: the automatic width, else the tapped one. */
        val app: WidthEstimate?,
        /** Photo pixels across the crack at the measured spot. */
        val crackPx: Double,
        /** The profile measurement's details, for calibrating its range without re-rendering. */
        val profile: CrackProfile.Result? = null,
    )

    /** The user's taps: true point plus an error of 3 to 8 px in a random direction. */
    fun tap(p: Pt, rnd: Random): Pt {
        val r = 3 + rnd.nextDouble() * 5
        val a = rnd.nextDouble() * 2 * Math.PI
        return Pt(p.x + r * cos(a), p.y + r * sin(a))
    }

    /**
     * Renders [n] scenes (half card, half marker) and runs every pipeline on each. Each pipeline
     * gets its own Random with the same seed, so all of them see the same simulated taps.
     */
    fun run(n: Int, pipelines: Map<String, (CrackScene, Random) -> Trial>, seed: Long = 20261218L): Map<String, List<Trial>> {
        val rows = (0 until n).toList().parallelStream().map { i ->
            val ref = if (i % 2 == 0) ScaleReference.CARD_ID1 else ScaleReference.MARKER_50
            val scene = CrackScene.render(Random(seed + i * 7919L), ref)
            val meta = scene.withoutPixels()
            pipelines.mapValues { (_, p) -> p(scene, Random(seed * 31 + i)).copy(scene = meta) }
        }.toList()
        return pipelines.keys.associateWith { k -> rows.map { it.getValue(k) } }
    }

    data class Stats(val n: Int, val failed: Int, val medAbs: Double, val medRel: Double, val p90Rel: Double, val bias: Double, val coverage: Double, val medRangeRel: Double)

    fun stats(trials: List<Trial>, pick: (Trial) -> WidthEstimate?): Stats {
        val ok = trials.mapNotNull { t -> pick(t)?.let { t.scene.widthMm to it } }
        if (ok.isEmpty()) return Stats(trials.size, trials.size, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        val abs = ok.map { (w, e) -> abs(e.valueMm - w) }.sorted()
        val rel = ok.map { (w, e) -> abs(e.valueMm - w) / w }.sorted()
        val signed = ok.map { (w, e) -> (e.valueMm - w) / w }.sorted()
        val cov = ok.count { (w, e) -> w >= e.lowMm && w <= e.highMm }.toDouble() / ok.size
        val range = ok.map { (w, e) -> (e.highMm - e.lowMm) / w }.sorted()
        return Stats(trials.size, trials.size - ok.size, abs[abs.size / 2], rel[rel.size / 2], rel[(rel.size * 9) / 10], signed[signed.size / 2], cov, range[range.size / 2])
    }

    fun report(label: String, trials: List<Trial>): String {
        val sb = StringBuilder()
        fun line(name: String, ts: List<Trial>, pick: (Trial) -> WidthEstimate?) {
            if (ts.isEmpty()) return
            val s = stats(ts, pick)
            sb.append(String.format(Locale.ROOT, "%-22s %4d %6.1f%% %8.3f %7.1f%% %7.1f%% %+7.1f%% %7.1f%% %8.2f\n",
                name, s.n, 100.0 * s.failed / s.n, s.medAbs, 100 * s.medRel, 100 * s.p90Rel, 100 * s.bias, 100 * s.coverage, s.medRangeRel))
        }
        fun header(title: String) {
            sb.append("\n").append(title).append("\n")
            sb.append(String.format(Locale.ROOT, "%-22s %4s %7s %8s %8s %8s %8s %8s %8s\n", "group", "n", "fail", "medAbsMm", "medRel", "p90Rel", "bias", "covered", "rangeW/w"))
        }
        sb.append("== $label: ${trials.size} scenes ==\n")
        val found = trials.filter { it.found != null }
        if (found.isNotEmpty()) sb.append("marker detected: ${found.count { it.found == true }} / ${found.size}\n")
        val ce = trials.mapNotNull { it.cornerErrPx }.sorted()
        if (ce.isNotEmpty()) sb.append(String.format(Locale.ROOT, "reference corner error px: median %.2f, p90 %.2f\n", ce[ce.size / 2], ce[ce.size * 9 / 10]))
        val below = trials.filter { it.profile?.belowResolution == true }
        if (below.isNotEmpty()) sb.append(String.format(Locale.ROOT, "flagged below resolution: %d; true width under the range's high end in %.1f%%\n",
            below.size, 100.0 * below.count { it.scene.widthMm <= it.profile!!.estimate.highMm } / below.size))
        for ((name, pick) in listOf<Pair<String, (Trial) -> WidthEstimate?>>("app (saved)" to { it.app }, "auto" to { it.auto }, "tapped" to { it.manual })) {
            header("-- $name --")
            line("all", trials, pick)
            line("card", trials.filter { it.scene.reference == ScaleReference.CARD_ID1 }, pick)
            line("marker", trials.filter { it.scene.reference == ScaleReference.MARKER_50 }, pick)
            for ((lo, hi) in listOf(0.2 to 0.5, 0.5 to 1.0, 1.0 to 2.0, 2.0 to 5.01)) line("width $lo-$hi mm", trials.filter { it.scene.widthMm >= lo && it.scene.widthMm < hi }, pick)
            for ((lo, hi) in listOf(0.0 to 1.0, 1.0 to 2.0, 2.0 to 4.0, 4.0 to 1e9)) line("crack $lo-${if (hi > 1e8) "inf" else hi} px", trials.filter { it.crackPx >= lo && it.crackPx < hi }, pick)
            for ((lo, hi) in listOf(0.0 to 15.0, 15.0 to 30.0, 30.0 to 45.01)) line("tilt $lo-$hi deg", trials.filter { it.scene.tiltDeg >= lo && it.scene.tiltDeg < hi }, pick)
            for ((lo, hi) in listOf(150.0 to 300.0, 300.0 to 450.0, 450.0 to 650.0)) line("ref ${lo.toInt()}-${hi.toInt()} px", trials.filter { it.scene.refPx >= lo && it.scene.refPx < hi }, pick)
        }
        return sb.toString()
    }

    fun write(label: String, text: String) {
        val dir = File("build/geo-bench").apply { mkdirs() }
        File(dir, "$label.txt").writeText(text)
        println(text)
    }
}
