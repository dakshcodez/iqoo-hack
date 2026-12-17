package com.gharparakh.report

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Parses hand-built KeyDescription structures that follow the AOSP attestation schema. */
class AttestationTest {

    private fun tlv(tag: ByteArray, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = content.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            else -> { out.write(0x82); out.write(n ushr 8); out.write(n and 0xff) }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun seq(vararg parts: ByteArray) = tlv(byteArrayOf(0x30), parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun set(vararg parts: ByteArray) = tlv(byteArrayOf(0x31), parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun int(v: Int) = tlv(byteArrayOf(0x02), java.math.BigInteger.valueOf(v.toLong()).toByteArray())
    private fun enum(v: Int) = tlv(byteArrayOf(0x0a), byteArrayOf(v.toByte()))
    private fun octets(b: ByteArray) = tlv(byteArrayOf(0x04), b)

    /** Context-specific, constructed, high tag number form: [tagNumber] EXPLICIT. */
    private fun explicit(tagNumber: Int, inner: ByteArray): ByteArray {
        val digits = ArrayList<Int>()
        var n = tagNumber
        do { digits.add(0, n and 0x7f); n = n ushr 7 } while (n > 0)
        val tag = byteArrayOf(0xbf.toByte()) + ByteArray(digits.size) { i ->
            (digits[i] or if (i < digits.size - 1) 0x80 else 0).toByte()
        }
        return tlv(tag, inner)
    }

    private val challenge = ByteArray(32) { it.toByte() }

    private fun keyDescription(level: Int, hardware: ByteArray, software: ByteArray) = seq(
        int(300), enum(level), int(300), enum(level),
        octets(challenge), octets(ByteArray(0)),
        software, hardware,
    )

    private val appId = octets(seq(set(seq(octets("com.gharparakh".toByteArray()), int(1))), set(octets(ByteArray(32)))))

    @Test
    fun readsLevelChallengeAuthAndPackage() {
        val der = keyDescription(
            level = 1,
            hardware = seq(explicit(504, int(2))),
            software = seq(explicit(709, appId)),
        )
        val d = Attestation.parseKeyDescription(der)

        assertEquals(300L, d.attestationVersion)
        assertEquals(AttestedSecurityLevel.TRUSTED_ENVIRONMENT, d.attestationSecurityLevel)
        assertArrayEquals(challenge, d.challenge)
        assertEquals(2L, d.userAuthType)
        assertNull(d.authTimeoutSeconds)
        assertTrue(d.requiresBiometricEveryUse)
        assertEquals("com.gharparakh", d.packageName)
    }

    @Test
    fun timeoutMeansNotEveryUse() {
        val der = keyDescription(level = 2, hardware = seq(explicit(504, int(2)), explicit(505, int(30))), software = seq())
        val d = Attestation.parseKeyDescription(der)

        assertEquals(AttestedSecurityLevel.STRONGBOX, d.attestationSecurityLevel)
        assertEquals(30L, d.authTimeoutSeconds)
        assertFalse(d.requiresBiometricEveryUse)
        assertNull(d.packageName)
    }

    @Test
    fun noAuthRequiredKeyIsNotBiometric() {
        val der = keyDescription(level = 0, hardware = seq(tlv(byteArrayOf(0xbf.toByte(), 0x83.toByte(), 0x77), tlv(byteArrayOf(0x05), ByteArray(0)))), software = seq())
        val d = Attestation.parseKeyDescription(der)

        assertEquals(AttestedSecurityLevel.SOFTWARE, d.attestationSecurityLevel)
        assertTrue(d.noAuthRequired)
        assertFalse(d.requiresBiometricEveryUse)
    }

    @Test(expected = DerException::class)
    fun truncatedInputIsRejected() {
        Attestation.parseKeyDescription(byteArrayOf(0x30, 0x10, 0x02))
    }
}
