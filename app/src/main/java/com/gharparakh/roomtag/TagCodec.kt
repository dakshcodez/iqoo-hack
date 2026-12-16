package com.gharparakh.roomtag

/**
 * Room tag payload, shared by QR codes now and NFC stickers at the Final:
 *
 *     gharparakh:v1:<flatId>:<roomCode>      for example  gharparakh:v1:b1204:BR2
 *
 * flatId and roomCode use letters, digits and hyphens only.
 */
data class RoomTag(val flatId: String, val roomCode: String)

object TagCodec {
    private const val PREFIX = "gharparakh"
    private const val VERSION = "v1"
    private val PART = Regex("^[A-Za-z0-9-]{1,32}$")

    fun encode(tag: RoomTag): String {
        require(PART.matches(tag.flatId)) { "Invalid flatId: ${tag.flatId}" }
        require(PART.matches(tag.roomCode)) { "Invalid roomCode: ${tag.roomCode}" }
        return "$PREFIX:$VERSION:${tag.flatId}:${tag.roomCode}"
    }

    /** Returns null for anything that is not a valid v1 room tag. */
    fun decode(payload: String): RoomTag? {
        val parts = payload.trim().split(':')
        if (parts.size != 4 || parts[0] != PREFIX || parts[1] != VERSION) return null
        val (flatId, roomCode) = parts[2] to parts[3]
        if (!PART.matches(flatId) || !PART.matches(roomCode)) return null
        return RoomTag(flatId, roomCode.uppercase())
    }
}

/** Anything that can report "the user is now in this room": QR now, NFC later, manual always. */
fun interface RoomTagSource {
    fun interface Listener { fun onTag(tag: RoomTag) }
    fun start(listener: Listener): AutoCloseable
}
