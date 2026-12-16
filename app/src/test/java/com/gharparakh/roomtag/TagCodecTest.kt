package com.gharparakh.roomtag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagCodecTest {
    @Test fun roundTrips() {
        val tag = RoomTag("b1204", "BR2")
        assertEquals("gharparakh:v1:b1204:BR2", TagCodec.encode(tag))
        assertEquals(tag, TagCodec.decode(TagCodec.encode(tag)))
    }

    @Test fun normalisesRoomCodeAndWhitespace() {
        assertEquals(RoomTag("b1204", "BR2"), TagCodec.decode("  gharparakh:v1:b1204:br2\n"))
    }

    @Test fun rejectsOtherPayloads() {
        assertNull(TagCodec.decode("https://example.com"))
        assertNull(TagCodec.decode("gharparakh:v2:b1204:BR2"))
        assertNull(TagCodec.decode("gharparakh:v1:b1204"))
        assertNull(TagCodec.decode("gharparakh:v1:b 1204:BR2"))
        assertNull(TagCodec.decode("gharparakh:v1:b1204:BR2:extra"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesToEncodeInvalidParts() {
        TagCodec.encode(RoomTag("flat:1", "BR2"))
    }
}
