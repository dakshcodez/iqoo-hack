package com.gharparakh.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HashingTest {
    @Test fun matchesKnownVectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Hashing.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Hashing.sha256Hex("abc".toByteArray()),
        )
    }

    @Test fun streamAndBytesAgree() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        assertEquals(Hashing.sha256Hex(bytes), Hashing.sha256Hex(bytes.inputStream()))
    }
}
