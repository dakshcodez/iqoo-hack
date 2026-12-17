package com.gharparakh.ml

import android.content.Context
import android.util.Log
import com.gharparakh.data.Hashing
import com.gharparakh.telemetry.LOG_TAG
import java.io.File
import java.io.IOException

/**
 * Finds model files and checks their hashes before loading.
 *
 * - Large models (speech, LLM) arrive in a one-time model pack at
 *   `/sdcard/Android/data/com.gharparakh/files/models/` (adb push or in-app import).
 * - Small models ship in APK assets under `models/` and are copied to no-backup storage, because
 *   runtimes need a real file to memory-map.
 *
 * A file is used only if its SHA-256 matches [ModelInfo.sha256]. A pack file that does not match
 * falls through to the bundled copy. A cached asset copy that does not match (an older model left
 * from a previous install, or a copy cut short) is copied again, so shipping a retrained model
 * under the same file name just works.
 */
class ModelRegistry(private val context: Context) {

    private val packDir: File? get() = context.getExternalFilesDir("models")
    private val assetCacheDir: File get() = File(context.noBackupFilesDir, "models").apply { mkdirs() }

    /** Returns the model file, or null if no copy with the expected hash exists. Call off the main thread. */
    fun resolve(fileName: String, info: ModelInfo): File? {
        packDir?.let { File(it, fileName) }?.takeIf { it.exists() }?.let { pack ->
            if (matches(pack, info)) return pack
            Log.w(LOG_TAG, "model pack file $fileName does not match ${info.name}/${info.version}; trying the bundled copy")
        }
        val cached = File(assetCacheDir, fileName)
        if (cached.exists() && matches(cached, info)) return cached
        if (!copyFromAssets(fileName, cached)) return null
        return cached.takeIf { matches(it, info) }
            ?: null.also { Log.w(LOG_TAG, "bundled model $fileName does not match ${info.name}/${info.version}") }
    }

    private fun matches(file: File, info: ModelInfo): Boolean =
        Hashing.sha256Hex(file).equals(info.sha256, ignoreCase = true)

    /** Copies through a temporary file and renames it, so a cut-short copy is never left under the real name. */
    private fun copyFromAssets(fileName: String, target: File): Boolean {
        val temp = File(target.parentFile, "$fileName.part")
        return try {
            context.assets.open("models/$fileName").use { input -> temp.outputStream().use { input.copyTo(it) } }
            target.delete()
            temp.renameTo(target)
        } catch (_: IOException) {
            temp.delete()
            false
        }
    }
}
