package com.gharparakh.roomtag

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.random.Random

/**
 * Synthetic benchmark of the room-tag decode path. Off by default because it takes minutes:
 *
 *     QR_BENCH=1 ./gradlew testDebugUnitTest --tests '*QrDecodeBenchmark*'
 *
 * QR_BENCH_N sets frames per level (default 60), QR_BENCH_EC=1 adds the error-correction
 * comparison, QR_BENCH_DUMP=<dir> saves one PNG per level. The table goes to
 * app/build/reports/qr-bench.md. Frames are rendered by [TagScene], so the numbers rank decoder
 * settings against each other; they are not phone decode rates.
 */
class QrDecodeBenchmark {

    private val n = System.getenv("QR_BENCH_N")?.toIntOrNull() ?: 60
    private val dumpDir = System.getenv("QR_BENCH_DUMP")?.let(::File)

    private val variants: List<Pair<String, QrDecodeOptions>> = run {
        val a = QrDecodeOptions.BASELINE
        val b = a.copy(tryHarder = true)
        val c = a.copy(globalHistogramFallback = true)
        listOf(
            "A baseline" to a,
            "B +try harder" to b,
            "C +global fallback" to c,
            "D C+inverted" to c.copy(invertedRetry = true),
            "R C+rotated 45°" to c.copy(rotatedRetry = true),
            "R75 C+rotated 45° of middle 75%" to c.copy(rotatedRetry = true, rotatedRegion = 0.75f),
            "E C+centre crop" to c.copy(centreCropRetry = true),
            "F C+half size" to c.copy(downscaleRetry = true),
            "G C+all codes" to c.copy(allCodes = true),
            "I G+aim zone" to c.copy(allCodes = true, aimRadius = 0.3f),
            "H C+R+E+F+G (no aim zone)" to c.copy(rotatedRetry = true, centreCropRetry = true, downscaleRetry = true, allCodes = true),
            "default" to QrDecodeOptions.DEFAULT,
        )
    }

    private val flats = listOf("tower-b-1204", "b1204", "green-heights-a-702", "i-ab12cd34ef56", "sai-residency-3-401")
    private val rooms = listOf("LIV", "BR1", "BR2", "KIT", "BAL", "BATH1", "DIN")

    private class Level(val sweep: String, val label: String, val make: (Random, Int) -> TagScene)

    /** Hand-held nuisance every frame gets: some tilt, any rotation, off-centre, slight blur and noise. */
    private fun base(rnd: Random, i: Int, ec: ErrorCorrectionLevel): TagScene {
        val flat = flats[rnd.nextInt(flats.size)]
        val room = rooms[rnd.nextInt(rooms.size)]
        val other = rooms.filter { it != room }[rnd.nextInt(rooms.size - 1)]
        return TagScene(
            payload = TagCodec.encode(RoomTag(flat, room)),
            otherTag = TagCodec.encode(RoomTag(flat, other)),
            ec = ec,
            qrPx = rnd.nextDouble(90.0, 140.0),
            tiltDeg = rnd.nextDouble(-15.0, 15.0),
            pitchDeg = rnd.nextDouble(-10.0, 10.0),
            rollDeg = rnd.nextDouble(0.0, 360.0),
            offsetX = rnd.nextDouble(-50.0, 50.0),
            offsetY = rnd.nextDouble(-40.0, 40.0),
            blurSigma = rnd.nextDouble(0.5, 0.9),
            noiseSigma = rnd.nextDouble(2.0, 3.0),
            motionAngleDeg = rnd.nextDouble(0.0, 180.0),
            glareU = rnd.nextDouble(-0.8, 0.8),
            glareV = rnd.nextDouble(-0.8, 0.8),
            occlusionSide = rnd.nextInt(4),
            occlusionAlong = rnd.nextDouble(0.0, 0.7),
            seed = rnd.nextLong() + i,
        )
    }

    private fun levels(ec: ErrorCorrectionLevel): List<Level> {
        fun sweep(name: String, vararg pts: Pair<String, (TagScene, Random) -> TagScene>) =
            pts.map { (label, f) -> Level(name, label) { rnd, i -> f(base(rnd, i, ec), rnd) } }
        fun sign(r: Random) = if (r.nextBoolean()) 1.0 else -1.0
        return sweep("perspective tilt", *listOf(0, 15, 30, 45, 55, 60).map { d ->
            "$d°" to { s: TagScene, r: Random -> s.copy(tiltDeg = d * sign(r), pitchDeg = 0.0) }
        }.toTypedArray()) +
            sweep("in-plane rotation", *listOf(0, 22, 45, 90).map { d ->
                "$d°" to { s: TagScene, _: Random -> s.copy(rollDeg = d.toDouble()) }
            }.toTypedArray()) +
            sweep("QR width in 640x480 frame", *listOf(160, 110, 80, 60, 48, 40, 34).map { px ->
                "$px px" to { s: TagScene, _: Random -> s.copy(qrPx = px.toDouble()) }
            }.toTypedArray()) +
            sweep("Gaussian blur", *listOf(0.5, 1.0, 1.5, 2.0, 2.5, 3.0).map { b ->
                "σ $b px" to { s: TagScene, _: Random -> s.copy(blurSigma = b) }
            }.toTypedArray()) +
            sweep("motion blur", *listOf(0, 3, 6, 9, 12, 16).map { m ->
                "$m px" to { s: TagScene, _: Random -> s.copy(motionPx = m.toDouble()) }
            }.toTypedArray()) +
            sweep("sensor noise", *listOf(2, 6, 10, 16, 24).map { v ->
                "σ $v" to { s: TagScene, _: Random -> s.copy(noiseSigma = v.toDouble()) }
            }.toTypedArray()) +
            sweep("low light", *listOf(1.0, 0.25, 0.12, 0.06, 0.03).map { l ->
                "×$l" to { s: TagScene, _: Random -> s.copy(light = l) }
            }.toTypedArray()) +
            sweep("low contrast", *listOf(1.0, 0.5, 0.3, 0.2, 0.12).map { c ->
                "×$c" to { s: TagScene, _: Random -> s.copy(contrast = c) }
            }.toTypedArray()) +
            sweep("glare blob", *listOf(0.0, 0.5, 1.0, 2.0, 4.0).map { g ->
                "peak ${g}× white" to { s: TagScene, _: Random -> s.copy(glare = g) }
            }.toTypedArray()) +
            sweep("JPEG", *listOf(0, 90, 70, 50, 30).map { q ->
                (if (q == 0) "raw" else "q$q") to { s: TagScene, _: Random -> s.copy(jpegQuality = q) }
            }.toTypedArray()) +
            sweep("finger occlusion", *listOf(0.0, 0.05, 0.10, 0.14).map { o ->
                "${(o * 100).toInt()}%" to { s: TagScene, _: Random -> s.copy(occlusion = o) }
            }.toTypedArray()) +
            sweep("paper curl", *listOf(0, 4, 8, 12, 16).map { mm ->
                "$mm mm" to { s: TagScene, _: Random -> s.copy(curlMm = mm.toDouble()) }
            }.toTypedArray()) +
            sweep("other things in frame", *Clutter.entries.map { c ->
                c.name.lowercase().replace('_', ' ') to { s: TagScene, _: Random -> s.copy(clutter = c) }
            }.toTypedArray()) +
            listOf(
                Level("combined", "moderate mix") { rnd, i -> handHeld(base(rnd, i, ec), rnd, hard = false) },
                Level("combined", "hard mix") { rnd, i -> handHeld(base(rnd, i, ec), rnd, hard = true) },
            )
    }

    /** Several nuisances at once, each drawn at random; harsher than a careful scan, by design. */
    private fun handHeld(s: TagScene, r: Random, hard: Boolean): TagScene {
        val k = if (hard) 1.6 else 1.0
        return s.copy(
            qrPx = r.nextDouble(if (hard) 38.0 else 50.0, 160.0),
            tiltDeg = r.nextDouble(0.0, if (hard) 55.0 else 40.0) * (if (r.nextBoolean()) 1 else -1),
            blurSigma = r.nextDouble(0.5, 1.6 * k),
            motionPx = if (r.nextDouble() < 0.5) r.nextDouble(0.0, 5.0 * k) else 0.0,
            noiseSigma = r.nextDouble(2.0, 8.0 * k),
            light = if (r.nextDouble() < 0.3) r.nextDouble(if (hard) 0.05 else 0.1, 0.4) else 1.0,
            contrast = if (r.nextDouble() < 0.3) r.nextDouble(if (hard) 0.2 else 0.35, 1.0) else 1.0,
            glare = if (r.nextDouble() < 0.3) r.nextDouble(0.0, 1.5 * k) else 0.0,
            jpegQuality = if (r.nextDouble() < 0.3) r.nextInt(50, 95) else 0,
            occlusion = if (r.nextDouble() < 0.2) r.nextDouble(0.0, 0.12) else 0.0,
            curlMm = r.nextDouble(0.0, 8.0 * k),
            clutter = Clutter.entries[r.nextInt(Clutter.entries.size)],
        )
    }

    private enum class Outcome { OK, MISS, OTHER_CODE, WRONG_ROOM }

    private fun classify(scene: TagScene, text: String?): Outcome = when {
        text == null -> Outcome.MISS
        text == scene.payload -> Outcome.OK
        TagCodec.decode(text) != null -> Outcome.WRONG_ROOM
        else -> Outcome.OTHER_CODE
    }

    private class Tally(var ok: Int = 0, var other: Int = 0, var wrong: Int = 0, var total: Int = 0)

    private fun decodeTimed(f: Frame, o: QrDecodeOptions, times: MutableList<Long>): String? {
        val t0 = System.nanoTime()
        val text = QrCodes.decode(f.luma, f.rowStride, f.width, f.height, o)
        times += System.nanoTime() - t0
        return text
    }

    @Test
    fun benchmark() {
        assumeTrue("Set QR_BENCH=1 to run", System.getenv("QR_BENCH") == "1")
        val out = StringBuilder()
        out.appendLine("# Room-tag QR decode benchmark (synthetic)")
        out.appendLine()
        out.appendLine("$n frames per level, 640x480 Y plane, printed tag geometry from RoomTagSheetPdf, EC ${QrCodes.TAG_EC_LEVEL}.")
        out.appendLine("Cells: % of frames decoded to the right payload. Wrong-room reads and other codes returned are counted below the table.")
        out.appendLine()
        out.appendLine("| Sweep | Level | " + variants.joinToString(" | ") { it.first } + " | wrong-room reads, A / default |")
        out.appendLine("|---|---|" + variants.joinToString("") { "---|" } + "---|")

        val allLevels = levels(QrCodes.TAG_EC_LEVEL)
        val totals = variants.map { Tally() }
        val times = variants.map { mutableListOf<Long>() }
        // Warm up the JIT so the first variant is not charged for it.
        base(Random(1), 0, QrCodes.TAG_EC_LEVEL).render().let { f -> repeat(30) { variants.forEach { (_, o) -> QrCodes.decode(f.luma, f.rowStride, f.width, f.height, o) } } }

        allLevels.forEachIndexed { li, level ->
            val rnd = Random(1000L + li)
            val tallies = variants.map { Tally() }
            var dumpedFailure = false
            repeat(n) { i ->
                val scene = level.make(rnd, i)
                val frame = scene.render()
                if (i == 0) dump(frame, "${level.sweep}-${level.label}")
                if (!dumpedFailure && classify(scene, QrCodes.decode(frame.luma, frame.rowStride, frame.width, frame.height)) != Outcome.OK) {
                    dumpedFailure = true
                    dump(frame, "fail-${level.sweep}-${level.label}")
                }
                variants.forEachIndexed { vi, (_, o) ->
                    val outcome = classify(scene, decodeTimed(frame, o, times[vi]))
                    for (t in listOf(tallies[vi], totals[vi])) {
                        t.total++
                        when (outcome) {
                            Outcome.OK -> t.ok++
                            Outcome.OTHER_CODE -> t.other++
                            Outcome.WRONG_ROOM -> t.wrong++
                            Outcome.MISS -> {}
                        }
                    }
                }
            }
            out.appendLine(
                "| ${level.sweep} | ${level.label} | " + tallies.joinToString(" | ") { pct(it.ok, it.total) } +
                    " | ${tallies.first().wrong} / ${tallies.last().wrong} |",
            )
            println("${level.sweep} ${level.label}: " + tallies.joinToString { pct(it.ok, it.total) })
        }
        out.appendLine("| **all levels** | | " + totals.joinToString(" | ") { "**${pct(it.ok, it.total)}**" } + " | |")
        out.appendLine("| wrong-room reads | | " + totals.joinToString(" | ") { "${it.wrong}" } + " | |")
        out.appendLine("| other code returned | | " + totals.joinToString(" | ") { "${it.other}" } + " | |")

        // Frames with no tag at all: what the analyzer pays while the user is still aiming.
        val emptyTimes = variants.map { mutableListOf<Long>() }
        val rnd = Random(7)
        repeat(n) { i ->
            val scene = base(rnd, i, QrCodes.TAG_EC_LEVEL).copy(offsetX = 100000.0, clutter = if (i % 2 == 0) Clutter.TEXT else Clutter.NONE)
            val frame = scene.render()
            variants.forEachIndexed { vi, (_, o) -> decodeTimed(frame, o, emptyTimes[vi]) }
        }
        out.appendLine()
        out.appendLine("JVM decode time per frame (laptop, ms; a proxy only, not phone timing):")
        out.appendLine()
        out.appendLine("| Variant | mean, all tag frames | p95, all tag frames | mean, frames with no tag | p95, no tag |")
        out.appendLine("|---|---|---|---|---|")
        variants.forEachIndexed { vi, (name, _) ->
            out.appendLine("| $name | ${ms(mean(times[vi]))} | ${ms(p95(times[vi]))} | ${ms(mean(emptyTimes[vi]))} | ${ms(p95(emptyTimes[vi]))} |")
        }

        if (System.getenv("QR_BENCH_EC") == "1") ecComparison(out)

        val report = File("build/reports/qr-bench.md")
        report.parentFile.mkdirs()
        report.writeText(out.toString())
        println(out)
    }

    /** The same scenes printed at error-correction M, Q and H, decoded with the default options. */
    private fun ecComparison(out: StringBuilder) {
        val ecs = listOf(ErrorCorrectionLevel.M, ErrorCorrectionLevel.Q, ErrorCorrectionLevel.H)
        out.appendLine()
        out.appendLine("Error-correction level at the printed 150 pt size, default decoder:")
        out.appendLine()
        out.appendLine("| Sweep | Level | " + ecs.joinToString(" | ") { "EC $it" } + " |")
        out.appendLine("|---|---|" + ecs.joinToString("") { "---|" })
        val keep = setOf("QR width in 640x480 frame", "finger occlusion", "glare blob", "Gaussian blur", "combined")
        val perEc = ecs.map { levels(it).filter { l -> l.sweep in keep } }
        val totals = ecs.map { Tally() }
        perEc[0].indices.forEach { li ->
            val cells = ecs.indices.map { ei ->
                val rnd = Random(1000L + li) // the same scenes for every level of EC
                val t = Tally()
                repeat(n) { i ->
                    val scene = perEc[ei][li].make(rnd, i)
                    val f = scene.render()
                    val ok = classify(scene, QrCodes.decode(f.luma, f.rowStride, f.width, f.height)) == Outcome.OK
                    for (tally in listOf(t, totals[ei])) {
                        tally.total++
                        if (ok) tally.ok++
                    }
                }
                pct(t.ok, t.total)
            }
            out.appendLine("| ${perEc[0][li].sweep} | ${perEc[0][li].label} | " + cells.joinToString(" | ") + " |")
            println("EC ${perEc[0][li].sweep} ${perEc[0][li].label}: $cells")
        }
        out.appendLine("| **all** | | " + totals.joinToString(" | ") { "**${pct(it.ok, it.total)}**" } + " |")
    }

    private fun dump(f: Frame, name: String) {
        val dir = dumpDir ?: return
        dir.mkdirs()
        val img = java.awt.image.BufferedImage(f.width, f.height, java.awt.image.BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until f.height) for (x in 0 until f.width) img.raster.setSample(x, y, 0, f.luma[y * f.rowStride + x].toInt() and 0xFF)
        ImageIO.write(img, "png", File(dir, name.replace(Regex("[^A-Za-z0-9.-]+"), "_") + ".png"))
    }

    private fun pct(k: Int, total: Int) = if (total == 0) "-" else "${(100.0 * k / total).toInt()}%"
    private fun mean(t: List<Long>) = t.average()
    private fun p95(t: List<Long>) = t.sorted()[(t.size * 95 / 100).coerceAtMost(t.size - 1)].toDouble()
    private fun ms(ns: Double) = "%.1f".format(ns / 1e6)
}
