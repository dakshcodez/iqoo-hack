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

/**
 * The flat part of a tag, derived from the flat's label so the same printed codes keep working
 * when the same flat is inspected again: "Tower B, 1204" becomes "tower-b-1204". A label with no
 * Latin letters or digits (for example one typed in Devanagari) falls back to the inspection id,
 * so its codes only work for that inspection.
 */
object FlatIds {
    fun fromLabel(label: String, inspectionId: String): String {
        val slug = label.lowercase()
            .map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("")
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(32)
            .trimEnd('-')
        return slug.ifEmpty { "i-" + inspectionId.filter { it.isLetterOrDigit() }.take(12) }
    }
}

/** Anything that can report "the user is now in this room": QR now, NFC later, manual always. */
fun interface RoomTagSource {
    fun interface Listener { fun onTag(tag: RoomTag) }
    fun start(listener: Listener): AutoCloseable
}
