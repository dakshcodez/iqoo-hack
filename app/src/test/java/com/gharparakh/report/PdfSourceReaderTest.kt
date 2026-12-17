package com.gharparakh.report

import com.gharparakh.data.Hashing
import com.gharparakh.report.ReportFixtures.keyPair
import com.gharparakh.report.ReportFixtures.photo
import com.gharparakh.report.ReportFixtures.photoSha
import com.gharparakh.report.ReportFixtures.reportBytes
import com.gharparakh.report.ReportFixtures.sign
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class PdfSourceReaderTest {
    private val dir: File = Files.createTempDirectory("pdfsource").toFile()

    @After
    fun cleanUp() {
        dir.parentFile?.listFiles { f -> f.name.startsWith("pdfsource") }?.forEach { it.deleteRecursively() }
    }

    private fun bundle(report: ByteArray, signature: SignatureJson, media: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val sig = ReportJsonFormat.encodeToString(SignatureJson.serializer(), signature).toByteArray()
        BundleWriter.write(out, report, sig, media.map { (name, bytes) -> BundleMediaSource(name) { ByteArrayInputStream(bytes) } })
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray, expected: String? = null) = PdfSourceReader.read(ByteArrayInputStream(bytes), File(dir, "work"), expected)

    @Test
    fun unpacksTheListedPhotoAndKeepsTheReport() {
        val report = reportBytes()
        val source = read(bundle(report, sign(keyPair(), report), mapOf("media/$photoSha.jpg" to photo)))

        assertEquals("Tower B, 1204", source.report.flatLabel)
        assertEquals(Hashing.sha256Hex(report), source.payloadSha256)
        val file = source.media.getValue("media/$photoSha.jpg")
        assertArrayEquals(photo, file.readBytes())
    }

    @Test
    fun swappedPhotoIsLeftOut() {
        val report = reportBytes()
        val source = read(bundle(report, sign(keyPair(), report), mapOf("media/$photoSha.jpg" to "another photo".toByteArray())))

        assertTrue(source.media.isEmpty())
    }

    @Test
    fun reportThatDoesNotMatchItsSignatureFileIsRefused() {
        val report = reportBytes()
        val signature = sign(keyPair(), report)
        val edited = Tamper.changeOneCharacter(report)!!.reportBytes
        val error = runCatching { read(bundle(edited, signature, emptyMap())) }.exceptionOrNull()

        assertTrue(error is PdfSourceException)
    }

    @Test
    fun fileChangedAfterVerificationIsRefused() {
        val report = reportBytes()
        val bytes = bundle(report, sign(keyPair(), report), emptyMap())
        val error = runCatching { read(bytes, expected = "0".repeat(64)) }.exceptionOrNull()

        assertTrue(error is PdfSourceException)
        assertEquals(Hashing.sha256Hex(report), read(bytes, expected = Hashing.sha256Hex(report)).payloadSha256)
    }

    @Test
    fun entryNamesNeverBecomePaths() {
        val report = reportBytes()
        read(bundle(report, sign(keyPair(), report), mapOf("media/../../escape.jpg" to photo, "media/clip.wav" to photo)))

        assertTrue(File(dir, "work").listFiles()!!.all { it.parentFile == File(dir, "work") })
        assertTrue(dir.walk().none { it.name == "escape.jpg" || it.name.endsWith(".wav") })
    }
}
