package com.gharparakh.tap.soundsense

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.tap.RoomTileSummary
import com.gharparakh.tap.TileScreeningVerdict
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Renders a room's Acoustic Tile Integrity Map to a high-resolution PNG byte array so it can be
 * stored in MediaFileStore with a SHA-256 hash, embedded in report.json / ReportPdf, and verified
 * inside the signed .gpr bundle.
 */
object TileHeatmapBitmap {
    fun renderPng(
        roomName: String,
        cells: List<TileInspectionCell>,
        summary: RoomTileSummary,
        screeningMode: String,
    ): ByteArray {
        val rows = (cells.maxOfOrNull { it.gridRows } ?: 4).coerceAtLeast(1)
        val cols = (cells.maxOfOrNull { it.gridCols } ?: 4).coerceAtLeast(1)
        val width = 960
        val headerH = 165f
        val footerH = 110f
        val pad = 36f
        val gap = 14f
        val cellW = (width - 2 * pad - (cols - 1) * gap) / cols
        val cellH = (cellW * 0.78f).coerceIn(96f, 160f)
        val gridH = rows * cellH + (rows - 1) * gap
        val height = (headerH + gridH + footerH).roundToInt()

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#FBF7F0"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A1F1D")
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4E4438")
            textSize = 21f
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 17f
            textAlign = Paint.Align.CENTER
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#DCCDB6")
        }

        c.drawText("Acoustic Tile Integrity Map — $roomName", pad, 56f, titlePaint)
        val anomalyStr = String.format(Locale.US, "%.1f%%", summary.anomalyPercent)
        c.drawText(
            "Tested ${summary.testedTiles}/${summary.totalTiles} tiles  ·  Anomaly rate: $anomalyStr  ·  Solid refs: ${summary.baselineCount}",
            pad,
            94f,
            subPaint,
        )
        c.drawText("Mode: $screeningMode (acoustic anomaly screening, not structural diagnosis)", pad, 126f, subPaint.apply { textSize = 17f })

        val byPos = cells.associateBy { it.rowIndex to it.colIndex }
        for (r in 0 until rows) {
            for (col in 0 until cols) {
                val cell = byPos[r to col]
                val left = pad + col * (cellW + gap)
                val top = headerH + r * (cellH + gap)
                val rect = RectF(left, top, left + cellW, top + cellH)

                val (bg, textCol, statusWord) = when (cell?.verdict) {
                    "SOLID_BASELINE" -> Triple(Color.parseColor("#17805A"), Color.WHITE, if (cell.isBaseline) "SOLID REF ★" else "SOLID")
                    "ACOUSTIC_ANOMALY" -> Triple(Color.parseColor("#C23B3B"), Color.WHITE, "ANOMALY")
                    "UNCERTAIN" -> Triple(Color.parseColor("#E5A100"), Color.parseColor("#231A00"), "UNCERTAIN")
                    else -> Triple(Color.parseColor("#E7DBC8"), Color.parseColor("#4E4438"), "UNTESTED")
                }
                fillPaint.color = bg
                c.drawRoundRect(rect, 18f, 18f, fillPaint)
                c.drawRoundRect(rect, 18f, 18f, strokePaint)

                badgePaint.color = textCol
                detailPaint.color = textCol
                val code = cell?.tileNumber ?: "T${r * cols + col + 1}"
                c.drawText(code, rect.centerX(), rect.centerY() - 12f, badgePaint)
                c.drawText(statusWord, rect.centerX(), rect.centerY() + 15f, detailPaint)
                if (cell != null && cell.sampleCount > 0) {
                    val conf = if (cell.verdict == TileScreeningVerdict.UNCERTAIN.name) "?" else "${(cell.confidence * 100).roundToInt()}%"
                    c.drawText("$conf · ${cell.sampleCount}x", rect.centerX(), rect.centerY() + 37f, detailPaint)
                }
            }
        }

        val legendY = headerH + gridH + 46f
        val legendItems = listOf(
            "#17805A" to "Similar to solid baseline",
            "#E5A100" to "Uncertain (retest)",
            "#C23B3B" to "Hollow-like acoustic anomaly",
            "#E7DBC8" to "Untested",
        )
        var lx = pad
        val legText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1A1F1D"); textSize = 18f }
        for ((hex, text) in legendItems) {
            fillPaint.color = Color.parseColor(hex)
            c.drawRoundRect(RectF(lx, legendY - 16f, lx + 22f, legendY + 6f), 5f, 5f, fillPaint)
            c.drawText(text, lx + 30f, legendY, legText)
            lx += 30f + legText.measureText(text) + 28f
        }

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
