package com.gharparakh.roomtag

import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import com.google.zxing.common.BitMatrix
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** One code on the sheet. */
data class SheetTag(val roomName: String, val roomCode: String, val payload: String)

/**
 * A4 PDF with six room codes per page, each with its room name and a dashed cut line.
 * QR modules are drawn as vector rectangles, so the codes stay sharp at any printer resolution.
 */
object RoomTagSheetPdf {
    // Internal so the JVM benchmark renders the tag exactly as printed.
    internal const val PAGE_W = 595 // A4 in PostScript points
    internal const val PAGE_H = 842
    internal const val MARGIN = 36f
    internal const val COLS = 2
    internal const val ROWS = 3
    internal const val QR_SIZE = 150f
    internal const val HEADER = 34f
    internal const val FOOTER = 22f
    internal const val QR_TOP = 22f

    fun write(out: OutputStream, heading: String, footer: String, tags: List<SheetTag>) {
        val doc = PdfDocument()
        try {
            tags.chunked(COLS * ROWS).forEachIndexed { pageIndex, pageTags ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageIndex + 1).create())
                drawPage(page.canvas, heading, footer, pageTags)
                doc.finishPage(page)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    private fun drawPage(canvas: android.graphics.Canvas, heading: String, footer: String, tags: List<SheetTag>) {
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val namePaint = Paint(headingPaint).apply { textSize = 18f; textAlign = Paint.Align.CENTER }
        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 8.5f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.MONOSPACE
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 9f }
        val cutPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
            pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
        }
        val modulePaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }

        canvas.drawText(heading, MARGIN, MARGIN + 12f, headingPaint)
        canvas.drawText(footer, MARGIN, PAGE_H - MARGIN + 6f, footerPaint)

        val top = MARGIN + HEADER
        val cellW = (PAGE_W - 2 * MARGIN) / COLS
        val cellH = (PAGE_H - top - MARGIN - FOOTER) / ROWS
        tags.forEachIndexed { i, tag ->
            val left = MARGIN + (i % COLS) * cellW
            val cellTop = top + (i / COLS) * cellH
            canvas.drawRect(left, cellTop, left + cellW, cellTop + cellH, cutPaint)
            val cx = left + cellW / 2
            val qrTop = cellTop + QR_TOP
            drawQr(canvas, QrCodes.encode(tag.payload), cx - QR_SIZE / 2, qrTop, QR_SIZE, modulePaint)
            canvas.drawText(tag.roomName, cx, qrTop + QR_SIZE + 26f, namePaint)
            canvas.drawText(tag.payload, cx, qrTop + QR_SIZE + 42f, smallPaint)
        }
    }

    /** Draws [m] as vector squares, one rectangle per run of dark modules. Shared with the report PDF. */
    fun drawQr(canvas: android.graphics.Canvas, m: BitMatrix, x: Float, y: Float, size: Float, paint: Paint) {
        val module = size / m.width
        for (row in 0 until m.height) {
            var col = 0
            while (col < m.width) {
                if (!m[col, row]) { col++; continue }
                val start = col
                while (col < m.width && m[col, row]) col++
                // One rectangle per horizontal run, slightly overlapping to avoid hairline gaps.
                canvas.drawRect(x + start * module, y + row * module, x + col * module + 0.05f, y + (row + 1) * module + 0.05f, paint)
            }
        }
    }
}

/** Hands an already written PDF to the system print dialog, which also offers "Save as PDF". */
class PdfFilePrintAdapter(private val file: File, private val jobName: String) : PrintDocumentAdapter() {
    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder(jobName).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build()
        callback.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal,
        callback: WriteResultCallback,
    ) {
        try {
            file.inputStream().use { input -> FileOutputStream(destination.fileDescriptor).use { input.copyTo(it) } }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(e.message)
        }
    }
}
