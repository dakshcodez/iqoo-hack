package com.gharparakh.report

import java.math.BigInteger
import java.security.cert.X509Certificate

/**
 * Minimal DER reader: enough to walk Android's key attestation extension.
 * Handles multi-byte tag numbers (the attestation lists use tags such as [504]) and definite lengths.
 */
class DerElement(val tagClass: Int, val constructed: Boolean, val tagNumber: Int, val content: ByteArray) {

    fun children(): List<DerElement> = Der.readAll(content)

    fun asLong(): Long = BigInteger(content).toLong()

    /** The single element inside an EXPLICIT context tag. */
    fun explicitInner(): DerElement = children().single()

    companion object {
        const val CLASS_UNIVERSAL = 0
        const val CLASS_CONTEXT = 2
        const val TAG_INTEGER = 2
        const val TAG_OCTET_STRING = 4
        const val TAG_ENUMERATED = 10
        const val TAG_SEQUENCE = 16
        const val TAG_SET = 17
    }
}

class DerException(message: String) : IllegalArgumentException(message)

object Der {
    fun readAll(bytes: ByteArray): List<DerElement> {
        val out = ArrayList<DerElement>()
        var offset = 0
        while (offset < bytes.size) {
            val (element, next) = read(bytes, offset)
            out += element
            offset = next
        }
        return out
    }

    fun readSingle(bytes: ByteArray): DerElement {
        val (element, next) = read(bytes, 0)
        if (next != bytes.size) throw DerException("Trailing bytes after DER element")
        return element
    }

    private fun read(bytes: ByteArray, start: Int): Pair<DerElement, Int> {
        var i = start
        fun next(): Int {
            if (i >= bytes.size) throw DerException("Truncated DER")
            return bytes[i++].toInt() and 0xff
        }

        val first = next()
        val tagClass = first ushr 6
        val constructed = first and 0x20 != 0
        var tagNumber = first and 0x1f
        if (tagNumber == 0x1f) {
            tagNumber = 0
            do {
                val b = next()
                tagNumber = (tagNumber shl 7) or (b and 0x7f)
                if (tagNumber > 0x1fffff) throw DerException("Tag number too large")
            } while (b and 0x80 != 0)
        }

        val lengthByte = next()
        val length = if (lengthByte < 0x80) {
            lengthByte
        } else {
            val count = lengthByte and 0x7f
            if (count == 0 || count > 4) throw DerException("Unsupported DER length")
            var len = 0L
            repeat(count) { len = (len shl 8) or next().toLong() }
            if (len > Int.MAX_VALUE) throw DerException("DER length too large")
            len.toInt()
        }
        if (length < 0 || i + length > bytes.size) throw DerException("DER length past end of data")
        val content = bytes.copyOfRange(i, i + length)
        return DerElement(tagClass, constructed, tagNumber, content) to (i + length)
    }
}

enum class AttestedSecurityLevel { SOFTWARE, TRUSTED_ENVIRONMENT, STRONGBOX, UNKNOWN }

/** The parts of Android's KeyDescription we show or check. Field names follow the AOSP schema. */
data class KeyDescription(
    val attestationVersion: Long,
    val attestationSecurityLevel: AttestedSecurityLevel,
    val keyMintSecurityLevel: AttestedSecurityLevel,
    val challenge: ByteArray,
    /** Bit field from the hardware-enforced list: 1 = PIN or password, 2 = biometric. Null if absent. */
    val userAuthType: Long?,
    /** Seconds the key stays usable after authentication. Null means every use needs authentication. */
    val authTimeoutSeconds: Long?,
    val noAuthRequired: Boolean,
    /** Package that created the key, from attestationApplicationId. Null if it could not be read. */
    val packageName: String?,
) {
    val requiresBiometricEveryUse: Boolean
        get() = !noAuthRequired && userAuthType != null && (userAuthType and 2L) != 0L && authTimeoutSeconds == null
}

object Attestation {
    /** OID of Android's key attestation certificate extension. */
    const val KEY_DESCRIPTION_OID = "1.3.6.1.4.1.11129.2.1.17"

    private const val TAG_NO_AUTH_REQUIRED = 503
    private const val TAG_USER_AUTH_TYPE = 504
    private const val TAG_AUTH_TIMEOUT = 505
    private const val TAG_ATTESTATION_APPLICATION_ID = 709

    /** Reads the attestation extension from a certificate, or null if it has none. */
    fun keyDescription(cert: X509Certificate): KeyDescription? {
        val wrapped = cert.getExtensionValue(KEY_DESCRIPTION_OID) ?: return null
        // getExtensionValue returns the DER OCTET STRING that wraps the extension's value.
        val octets = Der.readSingle(wrapped)
        return parseKeyDescription(octets.content)
    }

    fun parseKeyDescription(der: ByteArray): KeyDescription {
        val fields = Der.readSingle(der).children()
        if (fields.size < 8) throw DerException("KeyDescription has ${fields.size} fields, expected 8")
        val software = authorizationList(fields[6])
        val hardware = authorizationList(fields[7])
        return KeyDescription(
            attestationVersion = fields[0].asLong(),
            attestationSecurityLevel = securityLevel(fields[1].asLong()),
            keyMintSecurityLevel = securityLevel(fields[3].asLong()),
            challenge = fields[4].content,
            userAuthType = hardware[TAG_USER_AUTH_TYPE]?.explicitInner()?.asLong(),
            authTimeoutSeconds = hardware[TAG_AUTH_TIMEOUT]?.explicitInner()?.asLong(),
            noAuthRequired = hardware.containsKey(TAG_NO_AUTH_REQUIRED),
            packageName = (software[TAG_ATTESTATION_APPLICATION_ID] ?: hardware[TAG_ATTESTATION_APPLICATION_ID])
                ?.let { runCatching { packageName(it.explicitInner()) }.getOrNull() },
        )
    }

    private fun authorizationList(element: DerElement): Map<Int, DerElement> =
        element.children()
            .filter { it.tagClass == DerElement.CLASS_CONTEXT }
            .associateBy { it.tagNumber }

    /** attestationApplicationId is an OCTET STRING holding SEQUENCE { SET OF SEQUENCE { name, version }, ... }. */
    private fun packageName(octets: DerElement): String? {
        val appId = Der.readSingle(octets.content)
        val packageInfos = appId.children().firstOrNull() ?: return null
        val first = packageInfos.children().firstOrNull() ?: return null
        return String(first.children().first().content, Charsets.UTF_8)
    }

    private fun securityLevel(value: Long) = when (value) {
        0L -> AttestedSecurityLevel.SOFTWARE
        1L -> AttestedSecurityLevel.TRUSTED_ENVIRONMENT
        2L -> AttestedSecurityLevel.STRONGBOX
        else -> AttestedSecurityLevel.UNKNOWN
    }
}
