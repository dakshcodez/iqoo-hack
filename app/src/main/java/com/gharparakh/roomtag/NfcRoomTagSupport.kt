package com.gharparakh.roomtag

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Bundle
import com.gharparakh.R
import java.nio.charset.StandardCharsets

enum class NfcAvailability { AVAILABLE_ENABLED, AVAILABLE_DISABLED, NOT_SUPPORTED }

/**
 * Pure-JVM NDEF Text record codec for `gharparakh:v1:<flatId>:<roomCode>` room tags, paired with
 * Android [NfcAdapter.enableReaderMode] hardware integration for NFC-equipped devices (Galaxy F34
 * and the Final's iQOO 16) while preserving QR fallback on non-NFC devices (iQOO Z10).
 */
object NfcPayloadCodec {
    /** Encodes an NFC Forum Well-Known Text ("T") record body: [status byte][lang "en"][UTF-8 text]. */
    fun encodeWellKnownTextPayload(text: String, languageCode: String = "en"): ByteArray {
        val langBytes = languageCode.toByteArray(StandardCharsets.US_ASCII)
        val textBytes = text.toByteArray(StandardCharsets.UTF_8)
        require(langBytes.size <= 0x3F) { "Language code too long" }
        val out = ByteArray(1 + langBytes.size + textBytes.size)
        out[0] = (langBytes.size and 0x3F).toByte() // bit 7 = 0 -> UTF-8
        System.arraycopy(langBytes, 0, out, 1, langBytes.size)
        System.arraycopy(textBytes, 0, out, 1 + langBytes.size, textBytes.size)
        return out
    }

    /** Decodes an NFC Forum Well-Known Text ("T") record body back to UTF-8/UTF-16 string. */
    fun decodeWellKnownTextPayload(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val status = payload[0].toInt() and 0xFF
        val isUtf16 = (status and 0x80) != 0
        val langLen = status and 0x3F
        if (1 + langLen > payload.size) return null
        val charset = if (isUtf16) StandardCharsets.UTF_16 else StandardCharsets.UTF_8
        return String(payload, 1 + langLen, payload.size - 1 - langLen, charset)
    }
}

object NfcRoomTagHardware {
    private const val READER_FLAGS =
        NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V

    fun availability(context: Context): NfcAvailability {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)) {
            return NfcAvailability.NOT_SUPPORTED
        }
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return NfcAvailability.NOT_SUPPORTED
        return if (adapter.isEnabled) NfcAvailability.AVAILABLE_ENABLED else NfcAvailability.AVAILABLE_DISABLED
    }

    /**
     * Starts foreground NFC reader mode on [activity]. When an NTAG213/215 sticker is tapped:
     * - If [pendingWritePayload] returns a non-null payload string, writes it to the tag and calls [onWriteResult].
     * - Otherwise reads the first valid `gharparakh:v1:...` payload and invokes [onPayloadRead].
     */
    fun enableReader(
        activity: Activity,
        pendingWritePayload: () -> String? = { null },
        onPayloadRead: (String) -> Unit,
        onWriteResult: (Boolean, String) -> Unit = { _, _ -> },
    ): AutoCloseable {
        val adapter = NfcAdapter.getDefaultAdapter(activity)
            ?: return AutoCloseable { }
        if (!adapter.isEnabled) return AutoCloseable { }

        val callback = NfcAdapter.ReaderCallback { tag: Tag ->
            val toWrite = pendingWritePayload()
            if (toWrite != null) {
                val (ok, msg) = writeTag(activity, tag, toWrite)
                onWriteResult(ok, msg)
            } else {
                readTagPayload(tag)?.let(onPayloadRead)
            }
        }
        val extras = Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250) }
        adapter.enableReaderMode(activity, callback, READER_FLAGS, extras)
        return AutoCloseable {
            try { adapter.disableReaderMode(activity) } catch (_: Exception) {}
        }
    }

    private fun readTagPayload(tag: Tag): String? {
        val ndef = Ndef.get(tag) ?: return null
        val msg: NdefMessage = runCatching {
            ndef.connect()
            ndef.ndefMessage ?: ndef.cachedNdefMessage
        }.also {
            try { ndef.close() } catch (_: Exception) {}
        }.getOrNull() ?: return null

        for (record in msg.records) {
            val text = when {
                record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT) ->
                    NfcPayloadCodec.decodeWellKnownTextPayload(record.payload)
                else -> runCatching { String(record.payload, StandardCharsets.UTF_8) }.getOrNull()
            }
            if (text != null && TagCodec.decode(text) != null) return text.trim()
        }
        return null
    }

    private fun writeTag(context: Context, tag: Tag, payload: String): Pair<Boolean, String> {
        val record = NdefRecord(
            NdefRecord.TNF_WELL_KNOWN,
            NdefRecord.RTD_TEXT,
            ByteArray(0),
            NfcPayloadCodec.encodeWellKnownTextPayload(payload),
        )
        val message = NdefMessage(arrayOf(record))
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return runCatching {
                ndef.connect()
                if (!ndef.isWritable) return false to context.getString(R.string.nfc_write_read_only)
                if (ndef.maxSize < message.byteArrayLength) return false to context.getString(R.string.nfc_write_too_small)
                ndef.writeNdefMessage(message)
                true to context.getString(R.string.nfc_write_done, payload)
            }.getOrElse { false to (it.message ?: context.getString(R.string.nfc_write_failed)) }
                .also { try { ndef.close() } catch (_: Exception) {} }
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return runCatching {
                formatable.connect()
                formatable.format(message)
                true to context.getString(R.string.nfc_write_formatted, payload)
            }.getOrElse { false to (it.message ?: context.getString(R.string.nfc_format_failed)) }
                .also { try { formatable.close() } catch (_: Exception) {} }
        }
        return false to context.getString(R.string.nfc_no_ndef)
    }
}
