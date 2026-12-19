package com.gharparakh.room3d

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Keeps one room's geometry as a JSON file next to the inspection's media:
 * files/inspections/<inspectionId>/rooms/<roomId>/geometry.json.
 *
 * A file rather than a database table, so the shared `Finding` and `FlatRoom` entities and the
 * database schema stay as they are. Deleting an inspection's folder deletes its geometry too.
 */
class RoomGeometryStore(private val filesDir: File) {

    fun file(inspectionId: String, roomId: String): File =
        File(filesDir, "inspections/${safe(inspectionId)}/rooms/${safe(roomId)}/$FILE_NAME")

    fun load(inspectionId: String, roomId: String): RoomGeometry? {
        val f = file(inspectionId, roomId)
        if (!f.exists()) return null
        return runCatching { decode(f.readText()) }.getOrNull()
    }

    /** Every stored geometry of an inspection, by room id. */
    fun loadAll(inspectionId: String, roomIds: Collection<String>): Map<String, RoomGeometry> =
        roomIds.mapNotNull { id -> load(inspectionId, id)?.let { id to it } }.toMap()

    /** Writes through a temporary file, so a crash mid-write never leaves half a file. */
    fun save(inspectionId: String, roomId: String, geometry: RoomGeometry) {
        val f = file(inspectionId, roomId)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(encode(geometry))
        if (!tmp.renameTo(f)) {
            f.delete()
            check(tmp.renameTo(f)) { "could not save room geometry" }
        }
    }

    fun delete(inspectionId: String, roomId: String) {
        file(inspectionId, roomId).delete()
    }

    companion object {
        const val FILE_NAME = "geometry.json"

        val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        fun encode(g: RoomGeometry): String = json.encodeToString(RoomGeometry.serializer(), g)
        fun decode(text: String): RoomGeometry = json.decodeFromString(RoomGeometry.serializer(), text)

        /** Ids are UUIDs; anything else is reduced to safe file-name characters. */
        private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    }
}
