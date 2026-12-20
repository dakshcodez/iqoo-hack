package com.gharparakh.promise

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Pure-Kotlin digital PDF text stream extractor.
 *
 * Extracts readable ASCII/UTF-8 text operators (`(...) Tj`, `[...] TJ`, `'`, `"`) from uncompressed
 * and `/FlateDecode` compressed PDF streams without native dependencies. When a PDF is a scanned
 * image document (yielding little or no text stream), [OfflineOcrEngine] automatically renders each
 * page with Android's built-in `PdfRenderer` and runs offline Tesseract OCR.
 */
object PdfStreamTextExtractor {
    private val STREAM_REGEX = Regex("stream\\r?\\n", RegexOption.MULTILINE)

    fun extractText(pdfBytes: ByteArray): String {
        val rawLatin = String(pdfBytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var searchFrom = 0
        while (searchFrom < rawLatin.length) {
            val match = STREAM_REGEX.find(rawLatin, searchFrom) ?: break
            val dataStart = match.range.last + 1
            val endIdx = rawLatin.indexOf("endstream", dataStart)
            if (endIdx < 0) break

            val headerStart = (match.range.first - 260).coerceAtLeast(0)
            val dictHeader = rawLatin.substring(headerStart, match.range.first)
            // Trim trailing CR/LF right before endstream
            var dataEnd = endIdx
            while (dataEnd > dataStart && (pdfBytes[dataEnd - 1] == '\n'.code.toByte() || pdfBytes[dataEnd - 1] == '\r'.code.toByte())) {
                dataEnd--
            }
            val slice = pdfBytes.copyOfRange(dataStart, dataEnd)
            val decoded = if (dictHeader.contains("/FlateDecode") && !dictHeader.contains("/Subtype /Image") && !dictHeader.contains("/Subtype/Image")) {
                inflatePdfStream(slice)
            } else if (!dictHeader.contains("/Filter") && slice.size < 512_000) {
                slice
            } else {
                null
            }

            if (decoded != null) {
                val content = String(decoded, Charsets.ISO_8859_1)
                if (content.contains("BT") && (content.contains("Tj") || content.contains("TJ"))) {
                    val text = parseTextBlocks(content)
                    if (text.isNotBlank()) {
                        out.append(text).append('\n')
                    }
                }
            }
            searchFrom = endIdx + 9
        }
        return out.toString()
            .lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length >= 2 }
            .joinToString("\n")
    }

    private fun inflatePdfStream(compressed: ByteArray): ByteArray? {
        for (nowrap in listOf(false, true)) {
            val inflater = Inflater(nowrap)
            try {
                inflater.setInput(compressed)
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var guard = 0
                while (!inflater.finished() && guard++ < 512) {
                    val n = inflater.inflate(buf)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        bos.write(buf, 0, n)
                    }
                }
                if (bos.size() > 0) return bos.toByteArray()
            } catch (_: Exception) {
                // try alternate zlib wrap mode
            } finally {
                inflater.end()
            }
        }
        return null
    }

    private fun parseTextBlocks(stream: String): String {
        val sb = StringBuilder()
        var pos = 0
        while (pos < stream.length) {
            val bt = stream.indexOf("BT", pos)
            if (bt < 0) break
            val et = stream.indexOf("ET", bt + 2).let { if (it < 0) stream.length else it }
            val block = stream.substring(bt + 2, et)
            extractFromBtBlock(block, sb)
            sb.append('\n')
            pos = et + 2
        }
        return sb.toString()
    }

    private fun extractFromBtBlock(block: String, out: StringBuilder) {
        var i = 0
        while (i < block.length) {
            when (val ch = block[i]) {
                '(' -> {
                    val (lit, next) = readLiteralString(block, i + 1)
                    out.append(lit)
                    i = next
                }
                '[' -> {
                    val close = block.indexOf(']', i + 1)
                    if (close < 0) break
                    val arr = block.substring(i + 1, close)
                    var j = 0
                    while (j < arr.length) {
                        if (arr[j] == '(') {
                            val (lit, n2) = readLiteralString(arr, j + 1)
                            out.append(lit)
                            j = n2
                        } else if (arr[j] == '-') {
                            // Large negative kerning in TJ array represents a word space
                            val numEnd = (j + 1 until arr.length).firstOrNull { !arr[it].isDigit() && arr[it] != '.' } ?: arr.length
                            val kern = arr.substring(j + 1, numEnd).toDoubleOrNull() ?: 0.0
                            if (kern >= 120.0 && out.isNotEmpty() && out.last() != ' ') out.append(' ')
                            j = numEnd
                        } else {
                            j++
                        }
                    }
                    i = close + 1
                }
                'T' -> {
                    if (i + 1 < block.length && (block[i + 1] == 'd' || block[i + 1] == 'D' || block[i + 1] == '*' || block[i + 1] == 'm')) {
                        if (out.isNotEmpty() && out.last() != '\n' && out.last() != ' ') out.append('\n')
                        i += 2
                    } else {
                        i++
                    }
                }
                else -> {
                    if (ch == '\n' && out.isNotEmpty() && out.last() != ' ' && out.last() != '\n') {
                        out.append(' ')
                    }
                    i++
                }
            }
        }
    }

    private fun readLiteralString(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var depth = 1
        var i = start
        while (i < s.length && depth > 0) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val esc = s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append(' '); i += 2 }
                    '(', ')', '\\' -> { sb.append(esc); i += 2 }
                    in '0'..'7' -> {
                        val octEnd = minOf(s.length, i + 4)
                        val oct = s.substring(i + 1, octEnd).takeWhile { it in '0'..'7' }
                        oct.toIntOrNull(8)?.let { sb.append(it.toChar()) }
                        i += 1 + oct.length
                    }
                    else -> { sb.append(esc); i += 2 }
                }
            } else if (c == '(') {
                depth++
                sb.append(c)
                i++
            } else if (c == ')') {
                depth--
                if (depth > 0) sb.append(c)
                i++
            } else {
                if (c.code in 32..126) sb.append(c)
                i++
            }
        }
        return sb.toString() to i
    }
}
