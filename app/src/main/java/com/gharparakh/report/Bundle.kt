package com.gharparakh.report

import com.gharparakh.data.Hashing.toHex
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One media file to put in a bundle. [open] is called once, while writing. */
class BundleMediaSource(val entryName: String, val open: () -> InputStream)

object BundleWriter {
    fun write(out: OutputStream, reportBytes: ByteArray, signatureBytes: ByteArray, media: List<BundleMediaSource>) {
        ZipOutputStream(out).use { zip ->
            zip.putEntry(BundleLayout.REPORT, reportBytes)
            zip.putEntry(BundleLayout.SIGNATURE, signatureBytes)
            val written = HashSet<String>()
            for (m in media) {
                // Files are named by hash, so two findings sharing a photo share one entry.
                if (!written.add(m.entryName)) continue
                zip.putNextEntry(ZipEntry(m.entryName))
                m.open().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun ZipOutputStream.putEntry(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }
}

/**
 * What the verifier needs from a bundle. report.json and signature.json are kept as raw bytes;
 * media files are only hashed, as they stream past, so large photos are never held in memory.
 */
data class BundleContents(
    val reportBytes: ByteArray?,
    val signatureBytes: ByteArray?,
    /** Entry name to lowercase hex SHA-256. */
    val mediaHashes: Map<String, String>,
    /** Entry names that appeared more than once. A well-formed bundle has none. */
    val duplicateEntries: Set<String> = emptySet(),
)

class BundleFormatException(message: String) : IOException(message)

object BundleReader {
    private const val MAX_JSON_BYTES = 8L * 1024 * 1024
    private const val MAX_ENTRIES = 5_000

    fun read(input: InputStream): BundleContents {
        var report: ByteArray? = null
        var signature: ByteArray? = null
        val media = LinkedHashMap<String, String>()
        val seen = HashSet<String>()
        val duplicates = HashSet<String>()
        var count = 0

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) throw BundleFormatException("Too many files in bundle")
                val name = entry.name
                if (entry.isDirectory) continue
                if (!seen.add(name)) duplicates += name
                when {
                    name == BundleLayout.REPORT -> report = zip.readLimited(MAX_JSON_BYTES)
                    name == BundleLayout.SIGNATURE -> signature = zip.readLimited(MAX_JSON_BYTES)
                    name.startsWith(BundleLayout.MEDIA_DIR) -> media[name] = zip.sha256Hex()
                    else -> Unit // Extra files such as report.pdf are not part of the signed content.
                }
            }
        }
        if (count == 0) throw BundleFormatException("Not a GharParakh report file")
        return BundleContents(report, signature, media, duplicates)
    }

    private fun InputStream.readLimited(limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) throw BundleFormatException("File inside bundle is too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun InputStream.sha256Hex(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return digest.digest().toHex()
    }
}
