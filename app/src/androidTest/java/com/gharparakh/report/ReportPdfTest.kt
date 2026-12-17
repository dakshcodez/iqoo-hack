package com.gharparakh.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gharparakh.data.Hashing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Builds a signed bundle with real images, makes its PDF copy and renders the pages back with
 * PdfRenderer. The rendered pages are left under `pdf-test/` in the app's external files (or internal files) so they
 * can be pulled with adb and looked at.
 */
@RunWith(AndroidJUnit4::class)
class ReportPdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val outDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "pdf-test").apply { mkdirs() }

    private fun jpeg(): ByteArray {
        val b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.rgb(222, 214, 200))
            drawLine(300f, 80f, 420f, 520f, Paint().apply { color = Color.DKGRAY; strokeWidth = 5f })
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private fun overlay(): ByteArray {
        val b = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(160f, 30f, 280f, 330f, Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 4f })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun report(language: String, photo: Pair<String, String>, ov: Pair<String, String>): ReportJson {
        val longNote = List(40) { "Hairline crack continues behind the wardrobe and along the skirting." }.joinToString(" ")
        val findings = buildList {
            add(
                ReportFinding(
                    id = "f1", room = "BR2", type = "crack", originalType = "other", source = "vision", confidence = 0.82f, severity = "high",
                    surface = "wall", note = "Near the window", createdAt = "2026-12-17T15:10:00+05:30", model = "surface-mnv3s-20261217",
                    plan = PlanPoint(0.3f, 0.35f),
                    media = listOf(ReportMedia("photo", photo.first, photo.second), ReportMedia("overlay", ov.first, ov.second)),
                    measurements = listOf(ReportMeasurement("crack_width", 1.4, "mm", 1.0, 1.9, "two-point-v1")),
                ),
            )
            add(
                ReportFinding(
                    id = "f2", room = "BR2", type = "hollow_tile", source = "tap", confidence = 0.55f, severity = null,
                    note = longNote, createdAt = "2026-12-17T15:12:00+05:30", model = "tap-rule-1-uncalibrated",
                    media = listOf(ReportMedia("audio", "media/${"a".repeat(64)}.wav", "a".repeat(64))),
                ),
            )
            repeat(6) { i ->
                add(
                    ReportFinding(
                        id = "g$i", room = "KIT", type = "damp_patch", source = "manual", severity = "low",
                        note = "Stain under the sink, $i", createdAt = "2026-12-17T15:2$i:00+05:30",
                        plan = if (i == 0) PlanPoint(0.8f, 0.2f) else null,
                        media = listOf(ReportMedia("photo", photo.first, photo.second)),
                    ),
                )
            }
        }
        return ReportJson(
            inspectionId = "insp-1", flatLabel = "Tower B, 1204",
            startedAt = "2026-12-17T15:00:00+05:30", endedAt = "2026-12-17T15:40:00+05:30",
            app = ReportApp("com.gharparakh", "0.1.0", 1), device = ReportDevice("vivo", "I2407", "16", 36),
            language = language,
            rooms = listOf(ReportRoom("BR2", "Bedroom 2", "qr"), ReportRoom("KIT", "Kitchen", "manual"), ReportRoom("BAL", "Balcony", "manual")),
            findings = findings,
            summary = ReportSummary("Two cracks and a possible hollow tile in bedroom 2; damp under the kitchen sink.", language, "template", true),
            models = listOf(ReportModel("surface-mnv3s", "20261217"), ReportModel("tap-rule", "1-uncalibrated")),
            disclaimer = "A signature proves the report was not changed after signing. It does not prove that a photo is genuine or that a finding is correct.",
        )
    }

    private fun bundleFile(language: String): Pair<File, String> {
        val photo = jpeg()
        val ov = overlay()
        val photoEntry = "media/${Hashing.sha256Hex(photo)}.jpg" to Hashing.sha256Hex(photo)
        val ovEntry = "media/${Hashing.sha256Hex(ov)}.png" to Hashing.sha256Hex(ov)
        val reportBytes = ReportBuilder.encode(report(language, photoEntry, ovEntry))
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(reportBytes); sign() }
        val signature = SignatureJson(
            payloadSha256 = Hashing.sha256Hex(reportBytes),
            signature = Base64.getEncoder().encodeToString(sig),
            publicKey = Base64.getEncoder().encodeToString(keys.public.encoded),
            keySecurityLevel = "TRUSTED_ENVIRONMENT",
            signedAt = "2026-12-17T15:41:00+05:30",
        )
        val file = File(outDir, "test-$language.gpr")
        file.outputStream().use { out ->
            BundleWriter.write(
                out, reportBytes, ReportJsonFormat.encodeToString(SignatureJson.serializer(), signature).toByteArray(),
                listOf(
                    BundleMediaSource(photoEntry.first) { ByteArrayInputStream(photo) },
                    BundleMediaSource(ovEntry.first) { ByteArrayInputStream(ov) },
                ),
            )
        }
        return file to signature.payloadSha256
    }

    private fun renderPages(pdf: File, prefix: String): Int {
        PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            for (i in 0 until r.pageCount) {
                r.openPage(i).use { page ->
                    val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    File(outDir, "$prefix-page${i + 1}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            return r.pageCount
        }
    }

    @Test
    fun signerCopyRendersEveryRoomOverSeveralPages() {
        val (bundle, hash) = bundleFile("en")
        val pdf = File(outDir, "test-en.pdf").apply { delete() }
        ReportPdf.make(context, { bundle.inputStream() }, pdf, PdfOrigin.Signer, hash)

        assertTrue(pdf.readBytes().copyOfRange(0, 5).decodeToString() == "%PDF-")
        assertTrue(renderPages(pdf, "en") >= 2)
    }

    @Test
    fun hindiReportRendersInHindi() {
        val (bundle, hash) = bundleFile("hi")
        val pdf = File(outDir, "test-hi.pdf").apply { delete() }
        ReportPdf.make(context, { bundle.inputStream() }, pdf, PdfOrigin.Verifier("Samsung SM-E346B", System.currentTimeMillis()), hash)

        assertTrue(renderPages(pdf, "hi") >= 2)
    }

    @Test
    fun wrongExpectedHashMakesNoPdf() {
        val (bundle, _) = bundleFile("en")
        val pdf = File(outDir, "test-refused.pdf").apply { delete() }
        val error = runCatching { ReportPdf.make(context, { bundle.inputStream() }, pdf, PdfOrigin.Signer, "0".repeat(64)) }.exceptionOrNull()

        assertTrue(error is PdfSourceException)
        assertEquals(false, pdf.exists())
    }
}
