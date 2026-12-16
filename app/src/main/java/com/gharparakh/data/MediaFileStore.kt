package com.gharparakh.data

import java.io.File
import java.util.UUID

/**
 * Stores evidence files in app-private storage under
 * files/inspections/<inspectionId>/media/<sha256>.<ext> and returns the Media record.
 * Naming files by hash makes the report bundle layout match ARCHITECTURE.md 5.2.
 */
class MediaFileStore(private val filesDir: File) {

    fun save(inspectionId: String, findingId: String, kind: MediaKind, extension: String, bytes: ByteArray): Media {
        val sha = Hashing.sha256Hex(bytes)
        val relative = "inspections/$inspectionId/media/$sha.$extension"
        val file = File(filesDir, relative)
        file.parentFile?.mkdirs()
        if (!file.exists()) file.writeBytes(bytes)
        return Media(
            id = UUID.randomUUID().toString(),
            findingId = findingId,
            kind = kind,
            path = relative,
            sha256 = sha,
            createdAt = System.currentTimeMillis(),
        )
    }

    fun resolve(media: Media): File = File(filesDir, media.path)
}
