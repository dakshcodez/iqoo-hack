package com.gharparakh.promise.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.gharparakh.data.Hashing
import com.gharparakh.promise.PdfStreamTextExtractor
import com.gharparakh.telemetry.LOG_TAG
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

data class OcrResult(
    val text: String,
    /** Tesseract's mean word confidence; null when no OCR ran (text read from a digital PDF). */
    val meanConfidence: Int?,
    val elapsedMs: Long,
    val source: String,
)

/** Parsed appliance / fixture label fields from OCR text (shared by PromiseCheck and FixtureCheck). */
data class ParsedLabelInfo(
    val brand: String?,
    val modelNumber: String?,
    val serialNumber: String?,
    val rawText: String,
)

object ApplianceLabelParser {
    private val BRANDS = listOf(
        "Jaquar", "Hindware", "Kohler", "Cera", "Parryware", "Grohe", "Roca",
        "Kajaria", "Somany", "Nitco", "Johnson", "Orientbell",
        "Havells", "Legrand", "Schneider", "Anchor", "Roma", "Panasonic", "Polycab", "Finolex", "Wipro",
        "Crompton", "Atomberg", "Orient", "Bajaj", "Usha",
        "Carysil", "Nirali", "Franke", "Faber", "Elica",
        "Godrej", "Dorset", "Yale", "Europa", "Fenesta", "Saint-Gobain",
        "LG", "Samsung", "Bosch", "IFB", "Voltas", "Daikin", "Blue Star", "AO Smith", "Racold",
    )

    private val MODEL_REGEX = Regex("(?:model(?:\\s*no\\.?)?|cat(?:\\s*no\\.?)?|code|item)\\s*[:#\\-]?\\s*([A-Z0-9][A-Z0-9\\-/_]{2,22})", RegexOption.IGNORE_CASE)
    private val SERIAL_REGEX = Regex("(?:s\\s*/\\s*n|serial(?:\\s*no\\.?)?|sr\\.?\\s*no\\.?)\\s*[:#\\-]?\\s*([A-Z0-9][A-Z0-9\\-]{4,24})", RegexOption.IGNORE_CASE)
    private val FALLBACK_CODE_REGEX = Regex("\\b([A-Z]{2,5}[-/]?\\d{2,6}[A-Z0-9]*)\\b")

    fun parse(ocrText: String): ParsedLabelInfo {
        val clean = ocrText.trim()
        val brand = BRANDS.firstOrNull { b ->
            Regex("\\b${Regex.escape(b)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(clean)
        }
        val model = MODEL_REGEX.find(clean)?.groupValues?.getOrNull(1)
            ?: FALLBACK_CODE_REGEX.find(clean)?.groupValues?.getOrNull(1)
        val serial = SERIAL_REGEX.find(clean)?.groupValues?.getOrNull(1)
        return ParsedLabelInfo(brand = brand, modelNumber = model, serialNumber = serial, rawText = clean)
    }
}

/**
 * Staged on-device offline OCR engine backed by Tesseract 5 LSTM (Apache-2.0) and Android's
 * built-in [PdfRenderer]. Verifies the bundled `eng.traineddata` SHA-256 before loading, loads only
 * when OCR is requested, and releases native memory right after extraction.
 */
object OfflineOcrEngine {
    const val TRAINEDDATA_ASSET = "tessdata/eng.traineddata"
    const val EXPECTED_SHA256 = "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"
    private const val MAX_OCR_SIDE = 1800
    private val mutex = Mutex()

    private fun ensureTessBaseDir(context: Context): File? {
        val root = File(context.noBackupFilesDir, "ocr")
        val tessDir = File(root, "tessdata").apply { mkdirs() }
        val target = File(tessDir, "eng.traineddata")
        if (!target.exists()) {
            val bytes = runCatching {
                context.assets.open(TRAINEDDATA_ASSET).use { it.readBytes() }
            }.getOrNull() ?: return null
            val sha = Hashing.sha256Hex(bytes)
            if (!sha.equals(EXPECTED_SHA256, ignoreCase = true)) {
                Log.w(LOG_TAG, "OCR eng.traineddata hash mismatch: $sha")
                return null
            }
            target.writeBytes(bytes)
        }
        return root
    }

    suspend fun recognizeBitmap(context: Context, bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        mutex.withLock {
            val t0 = SystemClock.elapsedRealtime()
            val baseDir = ensureTessBaseDir(context)
                ?: return@withLock OcrResult("", 0, SystemClock.elapsedRealtime() - t0, "tessdata-missing")
            val prepped = preprocessForOcr(bitmap)
            val api = TessBaseAPI()
            try {
                if (!api.init(baseDir.absolutePath, "eng")) {
                    return@withLock OcrResult("", 0, SystemClock.elapsedRealtime() - t0, "tesseract-init-failed")
                }
                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                api.setImage(prepped)
                val text = api.utF8Text.orEmpty().trim()
                val conf = api.meanConfidence()
                OcrResult(text, conf, SystemClock.elapsedRealtime() - t0, "tesseract-lstm-eng")
            } catch (e: Throwable) {
                Log.w(LOG_TAG, "offline OCR failed", e)
                OcrResult("", 0, SystemClock.elapsedRealtime() - t0, "ocr-error")
            } finally {
                try { api.recycle() } catch (_: Exception) {}
                if (prepped !== bitmap) prepped.recycle()
            }
        }
    }

    /**
     * Extracts text from a PDF document URI (up to [maxPages] pages):
     * 1. Attempts fast digital PDF text stream extraction first.
     * 2. If the PDF is a scanned image PDF (sparse stream text), renders pages with Android's
     *    native [PdfRenderer] and runs [recognizeBitmap] on each page.
     */
    suspend fun extractPdf(context: Context, uri: Uri, maxPages: Int = 6): Pair<OcrResult, List<Bitmap>> = withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        val pdfBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withContext OcrResult("", 0, 0L, "pdf-unreadable") to emptyList()

        val tempPdf = File(context.cacheDir, "promise_ingest_${System.nanoTime()}.pdf")
        val previews = mutableListOf<Bitmap>()
        try {
            tempPdf.writeBytes(pdfBytes)
            val streamText = PdfStreamTextExtractor.extractText(pdfBytes)
            val pfd = ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val count = minOf(renderer.pageCount, maxPages)
                    val ocrBuilder = StringBuilder()
                    var confSum = 0
                    var ocrPages = 0
                    val needOcr = streamText.length < count * 45

                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val scale = if (needOcr) 2.2f else 1.2f
                            val w = (page.width * scale).roundToInt().coerceIn(400, 1800)
                            val h = (page.height * scale).roundToInt().coerceIn(400, 2400)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            if (i < 2) {
                                previews += Bitmap.createScaledBitmap(bmp, (w * 0.5f).roundToInt(), (h * 0.5f).roundToInt(), true)
                            }
                            if (needOcr) {
                                val pageOcr = recognizeBitmap(context, bmp)
                                if (pageOcr.text.isNotBlank()) {
                                    ocrBuilder.append(pageOcr.text).append('\n')
                                    confSum += pageOcr.meanConfidence ?: 0
                                    ocrPages++
                                }
                            }
                            bmp.recycle()
                        }
                    }

                    val result = if (!needOcr) {
                        OcrResult(streamText, null, SystemClock.elapsedRealtime() - t0, "pdf-digital-stream ($count pages)")
                    } else {
                        val avgConf = if (ocrPages > 0) confSum / ocrPages else 0
                        OcrResult(ocrBuilder.toString().trim(), avgConf, SystemClock.elapsedRealtime() - t0, "pdf-ocr ($count pages)")
                    }
                    result to previews
                }
            }
        } finally {
            tempPdf.delete()
        }
    }

    private fun preprocessForOcr(src: Bitmap): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        val scale = if (maxSide > MAX_OCR_SIDE) MAX_OCR_SIDE.toFloat() / maxSide else 1f
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        // Mild grayscale + contrast boost improves Tesseract accuracy on phone photos of paper/labels
        val cm = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.22f
        val translate = -24f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        cm.postConcat(contrastMatrix)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        canvas.drawBitmap(src, null, android.graphics.Rect(0, 0, w, h), paint)
        return out
    }
}
