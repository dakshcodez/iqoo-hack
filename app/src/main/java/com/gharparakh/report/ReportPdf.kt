package com.gharparakh.report

import com.gharparakh.ui.components.CONFIDENT_AT
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.gharparakh.R
import com.gharparakh.data.FindingType
import com.gharparakh.data.Severity
import com.gharparakh.inspect.PlanLayout
import com.gharparakh.roomtag.QrCodes
import com.gharparakh.roomtag.RoomTagSheetPdf
import com.gharparakh.ui.labelRes
import java.io.File
import java.io.OutputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Who made the PDF copy. */
sealed interface PdfOrigin {
    /** The signing phone, from the bundle it had just written. */
    data object Signer : PdfOrigin

    /** A verifier, from a bundle that had just passed every check, on [phone] at [atMs]. */
    data class Verifier(val phone: String, val atMs: Long) : PdfOrigin
}

/**
 * The human-readable copy of a signed report (ARCHITECTURE.md 5.2, "PDF"): A4, room by room, with
 * photos and their detection overlays, confidences, measurements with ranges, the honest limits,
 * the report hash and a QR of it. Drawn with Android's PdfDocument from a [PdfSource], in the
 * report's own language. The PDF is not signed; it says so, and points to the `.gpr` file.
 *
 * Layout runs twice: a dry run counts the pages so every footer can say "page n of N".
 */
class ReportPdfWriter(context: Context, private val source: PdfSource, private val origin: PdfOrigin) {
    private val report = source.report
    private val reportLocale: Locale = Locale.forLanguageTag(report.language)
    private val res = context.createConfigurationContext(
        // Not `apply { setLocale(...) }`: inside apply, a bare name would hit Configuration's own `locale` field.
        Configuration(context.resources.configuration).also { it.setLocale(reportLocale) },
    ).resources

    private fun s(id: Int, vararg args: Any): String = res.getString(id, *args)

    fun write(out: OutputStream) {
        val pages = Pager(null, 0).also { draw(it) }.pageCount
        val doc = PdfDocument()
        try {
            val pager = Pager(doc, pages)
            draw(pager)
            pager.finish()
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    // ---- content ----

    private fun draw(p: Pager) {
        p.start()
        header(p)
        trustBox(p)
        report.summary?.let { summary(p, it) }
        overview(p)
        plan(p)
        val byRoom = report.findings.groupBy { it.room }
        var number = 1
        for (room in report.rooms) {
            val findings = byRoom[room.code].orEmpty()
            roomHeading(p, room, findings.size)
            if (findings.isEmpty()) {
                p.paragraph(s(R.string.pdf_room_empty), small, after = 10f)
            }
            for (f in findings) finding(p, number++, f)
        }
        // Findings whose room code is not in the room list (should not happen, but never drop one).
        val known = report.rooms.map { it.code }.toSet()
        report.findings.filter { it.room !in known }.forEach { finding(p, number++, it) }
        report.tileMaps?.let { maps -> maps.forEach { tileMap(p, it) } }
        report.promiseChecks?.let { promiseChecks(p, it) }
        report.fixtureChecks?.let { fixtureChecks(p, it) }
        limits(p)
    }

    private fun roomName(code: String) = report.rooms.firstOrNull { it.code == code }?.name ?: code

    private fun sectionRule(p: Pager) {
        p.ensure(80f)
        p.canvas?.drawRect(p.left, p.y, p.left + p.width, p.y + 1.2f, rule)
        p.y += 10f
    }

    /** A room's tile grid: green like the solid baseline, amber uncertain, red hollow-like, grey untested. */
    private fun tileMap(p: Pager, map: ReportTileMap) {
        sectionRule(p)
        p.heading(s(R.string.pdf_tiles_heading, roomName(map.room)), sectionHeading)
        val tested = map.tiles.filter { it.samples > 0 }
        val anomalies = tested.count { it.verdict == "acoustic_anomaly" }
        val uncertain = tested.count { it.verdict == "uncertain" }
        val method = s(if (map.method == "baseline-comparison") R.string.pdf_tiles_method_baseline else R.string.pdf_tiles_method_model)
        p.paragraph(s(R.string.pdf_tiles_summary, tested.size, map.tiles.size, anomalies, uncertain, method), small, after = 6f)
        val cell = minOf(46f, (p.width * 0.6f) / map.cols.coerceAtLeast(1))
        val gridH = cell * map.rows
        p.ensure(gridH + 8f)
        val top = p.y
        p.canvas?.let { c ->
            for (t in map.tiles) {
                val x = p.left + t.col * cell
                val y = top + t.row * cell
                val fill = Paint().apply {
                    color = when {
                        t.samples == 0 -> 0xFFE4E4E4.toInt()
                        t.verdict == "acoustic_anomaly" -> 0xFFD9534F.toInt()
                        t.verdict == "uncertain" -> 0xFFF0B429.toInt()
                        else -> 0xFF3E9B5F.toInt()
                    }
                }
                c.drawRect(x + 1f, y + 1f, x + cell - 1f, y + cell - 1f, fill)
                val label = if (t.baseline) "${t.number}*" else t.number
                c.drawText(label, x + 4f, y + 12f, if (t.samples == 0) tileTextDark else tileText)
                if (t.samples > 0) c.drawText("${if (t.verdict == "uncertain") "?" else "${(t.confidence * 100).toInt()}%"} · ${t.samples}", x + 4f, y + cell - 5f, if (t.samples == 0) tileTextDark else tileText)
            }
        }
        p.y = top + gridH + 6f
        p.paragraph(s(R.string.pdf_tiles_legend), small, after = 4f)
        val audio = map.tiles.count { it.audio != null }
        if (audio > 0) p.paragraph(s(R.string.pdf_tiles_audio, audio), small, after = 10f) else p.y += 6f
    }

    private fun promiseChecks(p: Pager, items: List<ReportPromiseCheck>) {
        sectionRule(p)
        p.heading(s(R.string.pdf_promise_heading), sectionHeading)
        val counts = items.groupingBy { it.status }.eachCount()
        p.paragraph(
            s(
                R.string.pdf_promise_summary, counts["matched"] ?: 0, counts["possible_mismatch"] ?: 0,
                counts["missing"] ?: 0, counts["requires_manual_verification"] ?: 0,
            ),
            small, after = 8f,
        )
        for (item in items) {
            p.ensure(40f)
            p.paragraph("${item.item}  ·  ${roomName(item.room)}", bodyBold, after = 1f)
            p.paragraph("${s(R.string.pdf_promise_status)}: ${s(promiseStatusLabel(item.status))}", body, indent = 10f, after = 1f)
            val promised = listOfNotNull(
                item.expectedQuantity?.let { "×$it" }, item.expectedBrand, item.expectedMaterial,
                item.expectedDimension, item.expectedFinish, item.installRequirement,
            ).joinToString(", ")
            if (promised.isNotBlank()) p.paragraph("${s(R.string.pdf_promise_promised)}: $promised", body, indent = 10f, after = 1f)
            val observed = listOfNotNull(
                item.observedQuantity?.let { "×$it" }, item.observedBrand, item.observedCondition.takeIf { it.isNotBlank() },
            ).joinToString(", ")
            if (observed.isNotBlank()) p.paragraph("${s(R.string.pdf_promise_observed)}: $observed", body, indent = 10f, after = 1f)
            if (item.excerpt.isNotBlank()) p.paragraph("“${item.excerpt}”", smallItalic, indent = 10f, after = 1f)
            if (item.media.isNotEmpty()) p.paragraph(s(R.string.pdf_evidence_files, item.media.size), small, indent = 10f, after = 1f)
            p.y += 6f
        }
        p.paragraph(s(R.string.pdf_promise_limit), small, after = 10f)
    }

    private fun fixtureChecks(p: Pager, items: List<ReportFixtureCheck>) {
        sectionRule(p)
        p.heading(s(R.string.pdf_fixture_heading), sectionHeading)
        for ((room, checks) in items.groupBy { it.room }) {
            p.paragraph(roomName(room), bodyBold, after = 2f)
            for (c in checks) {
                val parts = buildList {
                    add(s(fixtureStatusLabel(c.status)))
                    if (c.totalPoints != null) add(s(R.string.pdf_fixture_points, c.workingPoints ?: 0, c.totalPoints))
                    listOfNotNull(c.brand, c.modelNumber, c.serialNumber?.let { "S/N $it" }).joinToString(" ").takeIf { it.isNotBlank() }?.let(::add)
                    if (c.userConfirmed) add(s(R.string.pdf_fixture_confirmed))
                    if (c.media.isNotEmpty()) add(s(R.string.pdf_evidence_files, c.media.size))
                }
                p.paragraph("•  ${c.fixture}: ${parts.joinToString(" · ")}", body, indent = 6f, after = 1f)
                if (c.notes.isNotBlank()) p.paragraph(c.notes, small, indent = 18f, after = 1f)
            }
            p.y += 6f
        }
        p.paragraph(s(R.string.pdf_fixture_limit), small, after = 10f)
    }

    private fun promiseStatusLabel(status: String): Int = when (status) {
        "matched" -> R.string.pdf_promise_status_matched
        "missing" -> R.string.pdf_promise_status_missing
        "possible_mismatch" -> R.string.pdf_promise_status_mismatch
        else -> R.string.pdf_promise_status_manual
    }

    private fun fixtureStatusLabel(status: String): Int = when (status) {
        "working" -> R.string.pdf_fixture_status_working
        "not_working" -> R.string.pdf_fixture_status_not_working
        "intermittent" -> R.string.pdf_fixture_status_intermittent
        "damaged" -> R.string.pdf_fixture_status_damaged
        else -> R.string.pdf_fixture_status_untested
    }

    /** Findings in the order [draw] numbers them: room by room, then any with an unknown room. */
    private fun numbered(): List<ReportFinding> {
        val byRoom = report.findings.groupBy { it.room }
        val known = report.rooms.map { it.code }.toSet()
        return report.rooms.flatMap { byRoom[it.code].orEmpty() } + report.findings.filter { it.room !in known }
    }

    /** The schematic floor plan with numbered pins, drawn as the app draws it ([PlanLayout]). */
    private fun plan(p: Pager) {
        if (report.rooms.isEmpty() || report.findings.isEmpty()) return
        val n = report.rooms.size
        val aspect = PlanLayout.aspect(n)
        var w = p.width
        var h = w / aspect
        if (h > PLAN_MAX_H) { h = PLAN_MAX_H; w = h * aspect }
        p.heading(s(R.string.pdf_plan_heading), sectionHeading)
        p.ensure(h + 6f)
        val ox = p.left
        val oy = p.y
        val rects = PlanLayout.rooms(n)
        val ordered = numbered()
        val pins = PlanLayout.pins(
            rects,
            ordered.map { f -> PlanLayout.PinInput(report.rooms.indexOfFirst { it.code == f.room }, f.plan?.x, f.plan?.y) },
        )
        p.canvas?.let { c ->
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.8f; color = 0xFF888888.toInt() }
            val name = text(7.5f, Typeface.BOLD)
            rects.forEachIndexed { i, r ->
                c.drawRect(ox + r.x * w, oy + r.y * h, ox + r.right * w, oy + r.bottom * h, outline)
                val label = TextUtils.ellipsize(report.rooms[i].name, name, r.w * w - 8f, TextUtils.TruncateAt.END).toString()
                c.drawText(label, ox + r.x * w + 4f, oy + r.y * h + 10f, name)
            }
            val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 6.5f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f }
            pins.sortedBy { it.placed }.forEach { pin ->
                val colour = PlanLayout.colorFor(ordered[pin.number - 1].type)
                val cx = ox + pin.x * w
                val cy = oy + pin.y * h
                if (pin.placed) {
                    fill.color = colour
                    c.drawCircle(cx, cy, PIN_R, fill)
                    number.color = Color.WHITE
                } else {
                    c.drawCircle(cx, cy, PIN_R, white)
                    ring.color = colour
                    c.drawCircle(cx, cy, PIN_R, ring)
                    number.color = colour
                }
                c.drawText(pin.number.toString(), cx, cy + 2.3f, number)
            }
        }
        p.y += h + 6f
        p.paragraph(s(R.string.pdf_plan_note), small, after = 14f)
    }

    private fun header(p: Pager) {
        p.paragraph(s(R.string.pdf_title).uppercase(reportLocale), label, after = 2f)
        p.paragraph(report.flatLabel, title, after = 6f)
        p.paragraph(s(R.string.pdf_period, time(report.startedAt), time(report.endedAt)), body, after = 1f)
        p.paragraph(
            s(R.string.pdf_phone, "${report.device.manufacturer} ${report.device.model}", report.device.android, report.app.version),
            small,
            after = 12f,
        )
    }

    private fun trustBox(p: Pager) {
        val qr = 96f
        val pad = 12f
        val textW = p.width - qr - 3 * pad
        val lines = listOf(
            Triple(s(R.string.pdf_signed, time(source.signature.signedAt)), bodyBold, 3f),
            Triple(s(R.string.pdf_key_level, s(securityLevelLabel(source.signature.keySecurityLevel))), small, 8f),
            Triple(s(R.string.pdf_hash_label), label, 2f),
            Triple(source.payloadSha256.chunked(4).joinToString(" "), mono, 8f),
            Triple(s(R.string.pdf_not_signed_note), small, 4f),
            Triple(originText(), small, 0f),
        )
        val layouts = lines.map { (text, paint, after) -> layout(text, paint, textW) to after }
        val textH = layouts.sumOf { (l, after) -> (l.height + after).toDouble() }.toFloat()
        val h = maxOf(textH, qr) + 2 * pad
        p.ensure(h)
        p.canvas?.let { c ->
            c.drawRoundRect(RectF(p.left, p.y, p.left + p.width, p.y + h), 8f, 8f, boxFill)
            var y = p.y + pad
            for ((l, after) in layouts) {
                c.save(); c.translate(p.left + pad, y); l.draw(c); c.restore()
                y += l.height + after
            }
            val qx = p.left + p.width - pad - qr
            c.drawRect(qx - 4f, p.y + pad - 4f, qx + qr + 4f, p.y + pad + qr + 4f, white)
            RoomTagSheetPdf.drawQr(c, QrCodes.encode(source.payloadSha256), qx, p.y + pad, qr, black)
        }
        p.y += h + 16f
    }

    private fun originText(): String = when (origin) {
        PdfOrigin.Signer -> s(R.string.pdf_made_signer)
        is PdfOrigin.Verifier -> s(
            R.string.pdf_made_verifier,
            origin.phone,
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(reportLocale)
                .format(java.time.Instant.ofEpochMilli(origin.atMs).atZone(java.time.ZoneId.systemDefault())),
        )
    }

    private fun summary(p: Pager, summary: ReportSummary) {
        p.heading(s(R.string.pdf_summary_heading), sectionHeading)
        p.paragraph(summary.text, body, after = 3f)
        val note = when {
            !summary.confirmedByUser -> R.string.pdf_summary_unconfirmed
            summary.draftedBy == "llm" -> R.string.pdf_summary_llm
            else -> R.string.pdf_summary_template
        }
        p.paragraph(s(note), small, after = 14f)
    }

    private fun overview(p: Pager) {
        p.heading(s(R.string.pdf_overview_heading), sectionHeading)
        val severities = report.findings.groupingBy { it.severity }.eachCount()
        val parts = listOf(
            "${s(R.string.hub_rooms_heading)} ${report.rooms.size}",
            "${s(R.string.stat_findings)} ${report.findings.size}",
            "${s(R.string.severity_high)} ${severities["high"] ?: 0}",
            "${s(R.string.severity_medium)} ${severities["medium"] ?: 0}",
            "${s(R.string.severity_low)} ${severities["low"] ?: 0}",
            "${s(R.string.severity_not_set)} ${severities[null] ?: 0}",
        )
        p.paragraph(parts.joinToString("   ·   "), body, after = 16f)
    }

    private fun roomHeading(p: Pager, room: ReportRoom, count: Int) {
        val tag = when (room.tag) {
            "qr" -> R.string.pdf_tag_qr
            "nfc" -> R.string.pdf_tag_nfc
            else -> R.string.pdf_tag_manual
        }
        // Keep the heading with at least the start of the room's first finding.
        p.ensure(64f)
        p.canvas?.drawRect(p.left, p.y, p.left + p.width, p.y + 1.2f, rule)
        p.y += 8f
        p.paragraph(room.name, roomTitle, after = 1f)
        p.paragraph("${room.code} · ${s(tag)} · ${s(R.string.stat_findings)} $count", small, after = if (room.roomGeometry == null) 8f else 2f)
        room.roomGeometry?.let { g ->
            val source = s(if (g.source == "ar") R.string.room_size_source_ar else R.string.room_size_source_manual)
            p.paragraph(s(R.string.room_size_estimate, source, num(g.floorArea), num(g.ceilingHeight)), small, after = 8f)
        }
    }

    private fun finding(p: Pager, number: Int, f: ReportFinding) {
        val type = enumOrNull<FindingType>(f.type)
        val severity = enumOrNull<Severity>(f.severity)
        val typeName = type?.let { s(it.labelRes()) } ?: f.type
        val severityName = severity?.let { s(it.labelRes()) } ?: s(R.string.severity_not_set)
        p.ensure(48f)
        val titleTop = p.y
        p.paragraph("$number.  $typeName", findingTitle, indent = 14f, after = 1f)
        p.canvas?.drawCircle(p.left + 5f, titleTop + 8f, 4.5f, severityPaint(severity))
        p.paragraph(severityName, bodyBold, indent = 14f, after = 3f)

        val facts = buildList {
            add(s(R.string.pdf_found_by, s(sourceLabel(f.source))))
            f.model?.let { add(s(R.string.pdf_model, it)) }
            f.confidence?.let { c ->
                val pct = (c * 100).roundToInt()
                add(if (c < CONFIDENT_AT) s(R.string.pdf_confidence_uncertain, pct) else s(R.string.pdf_confidence, pct))
            }
        }
        p.paragraph(facts.joinToString("  ·  "), small, indent = 14f, after = 2f)
        f.originalType?.let { o ->
            val original = enumOrNull<FindingType>(o)?.let { s(it.labelRes()) } ?: o
            p.paragraph(s(R.string.type_changed_from, original), smallItalic, indent = 14f, after = 2f)
        }
        f.surface?.takeIf { it.isNotBlank() }?.let { p.paragraph(s(R.string.pdf_surface, it), small, indent = 14f, after = 2f) }
        f.note.takeIf { it.isNotBlank() }?.let { p.paragraph(s(R.string.pdf_note, it), body, indent = 14f, after = 2f) }
        for (m in f.measurements) {
            val name = when (m.kind) {
                "crack_width" -> s(R.string.measure_crack_width)
                "tilt" -> s(R.string.measure_tilt)
                "flatness" -> s(R.string.measure_flatness)
                else -> m.kind
            }
            val value = if (m.low != m.high) s(R.string.finding_measure_range, num(m.value), m.unit, num(m.low), num(m.high)) else "${num(m.value)} ${m.unit}"
            p.paragraph("$name: $value  ·  ${s(R.string.finding_method, m.method)}", body, indent = 14f, after = 2f)
        }
        p.paragraph(s(R.string.pdf_recorded, time(f.createdAt)), small, indent = 14f, after = 6f)

        photos(p, f)
        for (a in f.media.filter { it.kind == "audio" }) {
            val name = a.file.substringAfterLast('/')
            p.paragraph(s(R.string.pdf_audio, name.take(12) + "…." + name.substringAfterLast('.')), small, indent = 14f, after = 2f)
        }
        if (f.media.isNotEmpty()) {
            val hashes = f.media.joinToString("\n") { "${it.kind}  ${it.sha256}" }
            p.paragraph(s(R.string.pdf_evidence_hashes), label, indent = 14f, after = 1f)
            p.paragraph(hashes, monoSmall, indent = 14f, after = 4f)
        }
        p.y += 10f
    }

    /** Photos two to a row, each with its detection overlay (paired by order, as on the finding screen). */
    private fun photos(p: Pager, f: ReportFinding) {
        val photos = f.media.filter { it.kind == "photo" }
        if (photos.isEmpty()) return
        val overlays = f.media.filter { it.kind == "overlay" }
        val gap = 10f
        val boxW = (p.width - 14f - gap) / 2
        val boxH = boxW * 3f / 4f
        photos.chunked(2).forEachIndexed { row, pair ->
            p.ensure(boxH + 6f)
            pair.forEachIndexed { col, photo ->
                val x = p.left + 14f + col * (boxW + gap)
                val box = RectF(x, p.y, x + boxW, p.y + boxH)
                p.canvas?.let { c ->
                    c.drawRect(box, boxFill)
                    val file = source.media[photo.file]
                    if (file == null) {
                        val l = layout(s(R.string.pdf_photo_missing), small, boxW - 16f)
                        c.save(); c.translate(box.left + 8f, box.centerY() - l.height / 2f); l.draw(c); c.restore()
                    } else {
                        val dest = drawImage(c, file, box)
                        val overlay = overlays.getOrNull(row * 2 + col)?.let { source.media[it.file] }
                        if (dest != null && overlay != null) drawImage(c, overlay, dest, fill = true)
                    }
                }
            }
            p.y += boxH + 6f
        }
        p.y += 2f
    }

    private fun limits(p: Pager) {
        p.ensure(120f)
        p.canvas?.drawRect(p.left, p.y, p.left + p.width, p.y + 1.2f, rule)
        p.y += 10f
        p.heading(s(R.string.pdf_limits_heading), sectionHeading)
        val items = listOf(report.disclaimer, s(R.string.limit_fingerprint), s(R.string.limit_crack), s(R.string.limit_tap), s(R.string.limit_survey))
        for (item in items.distinct()) p.paragraph("•  $item", body, after = 4f)
        if (report.models.isNotEmpty()) {
            p.y += 8f
            p.heading(s(R.string.pdf_models_heading), sectionHeading)
            p.paragraph(report.models.joinToString("\n") { m -> listOf(m.name, m.version).filter { it.isNotBlank() }.joinToString(" ") }, small, after = 4f)
        }
    }

    // ---- helpers ----

    /**
     * Draws [file] inside [box], fit-centred (or stretched to [box] when [fill], for an overlay that
     * was drawn on a frame of the same shape as the photo). Returns the rectangle it used.
     */
    private fun drawImage(c: Canvas, file: File, box: RectF, fill: Boolean = false): RectF? {
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // PdfDocument stores images losslessly, so size is set here: 1.8 pixels per point
                // (about 130 dpi printed) keeps one photo near 250 kB.
                val maxSide = (maxOf(box.width(), box.height()) * 1.8f).roundToInt()
                val scale = min(1f, maxSide.toFloat() / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        }.getOrNull() ?: return null
        val dest = if (fill) box else {
            val s = min(box.width() / bitmap.width, box.height() / bitmap.height)
            val w = bitmap.width * s
            val h = bitmap.height * s
            RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2)
        }
        c.drawBitmap(bitmap, null, dest, imagePaint)
        bitmap.recycle()
        return dest
    }

    private fun time(iso: String): String = runCatching {
        OffsetDateTime.parse(iso).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(reportLocale))
    }.getOrDefault(iso)

    private fun num(x: Double) = String.format(reportLocale, "%.2f", x)

    private inline fun <reified E : Enum<E>> enumOrNull(value: String?): E? =
        value?.let { v -> enumValues<E>().firstOrNull { it.name.equals(v, ignoreCase = true) } }

    private fun sourceLabel(source: String): Int = when (source) {
        "vision" -> R.string.source_vision
        "tap" -> R.string.source_tap
        "measure" -> R.string.source_measure
        "voice" -> R.string.source_voice
        "promise" -> R.string.source_promise
        "fixture" -> R.string.source_fixture
        "soundsense" -> R.string.source_soundsense
        else -> R.string.source_manual
    }

    private fun severityPaint(severity: Severity?) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = when (severity) {
            Severity.HIGH -> 0xFFB3261E.toInt()
            Severity.MEDIUM -> 0xFFC77700.toInt()
            Severity.LOW -> 0xFF2E7D32.toInt()
            null -> 0xFF9E9E9E.toInt()
        }
    }

    private fun layout(text: String, paint: TextPaint, width: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .build()

    // ---- paints ----

    private fun text(size: Float, style: Int = Typeface.NORMAL, colour: Int = Color.BLACK, family: Typeface = Typeface.DEFAULT) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = colour
            typeface = Typeface.create(family, style)
        }

    private val title = text(22f, Typeface.BOLD)
    private val sectionHeading = text(13f, Typeface.BOLD)
    private val roomTitle = text(15f, Typeface.BOLD)
    private val findingTitle = text(12f, Typeface.BOLD)
    private val body = text(10f)
    private val bodyBold = text(10f, Typeface.BOLD)
    private val small = text(8.5f, colour = 0xFF444444.toInt())
    private val smallItalic = text(8.5f, Typeface.ITALIC, 0xFF444444.toInt())
    private val label = text(8f, Typeface.BOLD, 0xFF555555.toInt())
    private val mono = text(8.5f, family = Typeface.MONOSPACE)
    private val monoSmall = text(6.5f, colour = 0xFF555555.toInt(), family = Typeface.MONOSPACE)
    private val footer = text(7.5f, colour = 0xFF666666.toInt())
    private val boxFill = Paint().apply { color = 0xFFF1F3F2.toInt() }
    private val rule = Paint().apply { color = 0xFFCCCCCC.toInt() }
    private val white = Paint().apply { color = Color.WHITE }
    private val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val tileText = text(7f, Typeface.BOLD, Color.WHITE)
    private val tileTextDark = text(7f, Typeface.BOLD, 0xFF555555.toInt())

    /**
     * Flows content down A4 pages. With no [doc] it only measures (the dry run), so [pageCount] is
     * known before the real pass draws "page n of N".
     */
    private inner class Pager(private val doc: PdfDocument?, private val totalPages: Int) {
        val left = 40f
        val width = PAGE_W - 2 * left
        private val top = 40f
        private val bottom = PAGE_H - 46f
        var y = top
        var pageCount = 0
            private set
        private var page: PdfDocument.Page? = null
        val canvas: Canvas? get() = page?.canvas

        fun start() = newPage()

        fun ensure(height: Float) {
            if (y + height > bottom && y > top) newPage()
        }

        private fun newPage() {
            finish()
            pageCount++
            y = top
            if (doc != null) page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W.toInt(), PAGE_H.toInt(), pageCount).create())
        }

        fun finish() {
            val current = page ?: return
            val text = s(R.string.pdf_footer, report.flatLabel, source.payloadSha256.take(16).chunked(4).joinToString(" "), pageCount, totalPages)
            current.canvas.drawText(text, left, PAGE_H - 24f, footer)
            doc?.finishPage(current)
            page = null
        }

        fun heading(text: String, paint: TextPaint) {
            ensure(40f)
            paragraph(text, paint, after = 5f)
        }

        /** Text that wraps to [width] and breaks across pages between lines. */
        fun paragraph(text: String, paint: TextPaint, indent: Float = 0f, after: Float = 4f) {
            val l = layout(text, paint, width - indent)
            var line = 0
            while (line < l.lineCount) {
                ensure((l.getLineBottom(line) - l.getLineTop(line)).toFloat())
                var last = line
                while (last + 1 < l.lineCount && y + (l.getLineBottom(last + 1) - l.getLineTop(line)) <= bottom) last++
                val from = l.getLineTop(line).toFloat()
                val to = l.getLineBottom(last).toFloat()
                canvas?.let { c ->
                    c.save()
                    c.translate(left + indent, y - from)
                    c.clipRect(0f, from, width - indent, to)
                    l.draw(c)
                    c.restore()
                }
                y += to - from
                line = last + 1
            }
            y += after
        }
    }

    private companion object {
        const val PAGE_W = 595f // A4 in PostScript points
        const val PAGE_H = 842f
        /** Tallest the floor plan may be, so it leaves room on its page. */
        const val PLAN_MAX_H = 300f
        const val PIN_R = 6.5f
    }
}

/** Unpacks a bundle and writes its PDF copy to [target], replacing any earlier copy atomically. */
object ReportPdf {
    fun make(context: Context, bundle: () -> java.io.InputStream, target: File, origin: PdfOrigin, expectedPayloadSha256: String? = null) {
        val work = File(context.cacheDir, "pdf-work-${System.nanoTime()}")
        try {
            val source = bundle().use { PdfSourceReader.read(it, work, expectedPayloadSha256) }
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.outputStream().buffered().use { ReportPdfWriter(context, source, origin).write(it) }
            if (!temp.renameTo(target)) {
                temp.delete()
                error("Could not save the PDF")
            }
        } finally {
            work.deleteRecursively()
        }
    }

    /** The PDF copy kept next to a bundle: `reports/<name>.pdf`. */
    fun fileFor(bundle: File): File = File(bundle.parentFile, bundle.nameWithoutExtension + ".pdf")
}
