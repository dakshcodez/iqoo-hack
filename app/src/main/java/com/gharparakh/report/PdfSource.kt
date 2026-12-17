package com.gharparakh.report

import com.gharparakh.data.Hashing
import com.gharparakh.data.Hashing.toHex
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * What the PDF copy is drawn from: the report.json and signature.json of a signed bundle, and the
 * photos it lists, unpacked to [mediaDir]. The PDF is always made from a bundle, never from the
 * database, so it shows exactly what was signed.
 */
class PdfSource(
    val report: ReportJson,
    val signature: SignatureJson,
    /** SHA-256 of the report.json bytes, checked against signature.json while reading. */
    val payloadSha256: String,
    /** Bundle entry name (`media/<sha>.jpg`) to an unpacked file whose hash matched the listing. */
    val media: Map<String, File>,
)

class PdfSourceException(message: String) : Exception(message)

/** Reads a `.gpr` bundle for [PdfSource]. Pure JVM code, so it is unit-tested. */
object PdfSourceReader {
    private const val MAX_JSON_BYTES = 8L * 1024 * 1024
    /** Only images go into the PDF; tap recordings stay in the bundle. */
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png")

    /**
     * Unpacks [input] into [dir] (which should be empty). Fails if report.json does not hash to the
     * payloadSha256 in signature.json, or to [expectedPayloadSha256] when one is given (the verifier
     * passes the hash it just verified, so a file swapped in between cannot be drawn). An image whose
     * hash differs from the one report.json lists for it is left out, and the PDF says so.
     */
    fun read(input: InputStream, dir: File, expectedPayloadSha256: String? = null): PdfSource {
        dir.mkdirs()
        var reportBytes: ByteArray? = null
        var signatureBytes: ByteArray? = null
        val unpacked = HashMap<String, Pair<File, String>>()
        ZipInputStream(input).use { zip ->
            var index = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) continue
                when {
                    name == BundleLayout.REPORT -> reportBytes = zip.readLimited()
                    name == BundleLayout.SIGNATURE -> signatureBytes = zip.readLimited()
                    name.startsWith(BundleLayout.MEDIA_DIR) && name.substringAfterLast('.').lowercase() in IMAGE_EXTENSIONS -> {
                        if (name in unpacked) continue
                        // Never use the entry name as a path: it is untrusted.
                        val file = File(dir, "m${index++}.${name.substringAfterLast('.').lowercase()}")
                        unpacked[name] = file to zip.copyHashing(file)
                    }
                    else -> Unit
                }
            }
        }
        val reportRaw = reportBytes ?: throw PdfSourceException("The file has no report.json")
        val signatureRaw = signatureBytes ?: throw PdfSourceException("The file has no signature.json")
        val signature = runCatching { ReportJsonFormat.decodeFromString(SignatureJson.serializer(), signatureRaw.decodeToString()) }
            .getOrElse { throw PdfSourceException("signature.json cannot be read") }
        val payloadHex = Hashing.sha256Hex(reportRaw)
        if (!payloadHex.equals(signature.payloadSha256, ignoreCase = true)) throw PdfSourceException("report.json does not match its signature file")
        if (expectedPayloadSha256 != null && !payloadHex.equals(expectedPayloadSha256, ignoreCase = true)) {
            throw PdfSourceException("The file changed after it was verified")
        }
        val report = runCatching { ReportJsonFormat.decodeFromString(ReportJson.serializer(), reportRaw.decodeToString()) }
            .getOrElse { throw PdfSourceException("report.json cannot be read") }

        val listed = report.findings.flatMap { it.media }.associate { it.file to it.sha256.lowercase() }
        val media = HashMap<String, File>()
        for ((name, pair) in unpacked) {
            val (file, hash) = pair
            if (listed[name] == hash) media[name] = file else file.delete()
        }
        return PdfSource(report, signature, payloadHex, media)
    }

    private fun InputStream.readLimited(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_JSON_BYTES) throw PdfSourceException("File inside the bundle is too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun InputStream.copyHashing(target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        target.outputStream().use { out ->
            while (true) {
                val n = read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                out.write(buffer, 0, n)
            }
        }
        return digest.digest().toHex()
    }
}
