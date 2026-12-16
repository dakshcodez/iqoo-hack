package com.gharparakh.ml

import android.content.Context
import com.gharparakh.data.Hashing
import java.io.File

/**
 * Finds model files and checks their hashes before loading.
 *
 * - Small models ship in APK assets under `models/` and are copied to no-backup storage on first use,
 *   because runtimes need a real file to memory-map.
 * - Large models (speech, LLM) arrive in a one-time model pack at
 *   `/sdcard/Android/data/com.gharparakh/files/models/` (adb push or in-app import).
 */
class ModelRegistry(private val context: Context) {

    private val packDir: File? get() = context.getExternalFilesDir("models")
    private val assetCacheDir: File get() = File(context.noBackupFilesDir, "models").apply { mkdirs() }

    /** Returns the model file, or null if it is missing or its hash does not match [info]. */
    fun resolve(fileName: String, info: ModelInfo): File? {
        val file = packDir?.let { File(it, fileName) }?.takeIf { it.exists() } ?: copyFromAssets(fileName) ?: return null
        val actual = Hashing.sha256Hex(file)
        return if (actual.equals(info.sha256, ignoreCase = true)) file else null
    }

    private fun copyFromAssets(fileName: String): File? {
        val target = File(assetCacheDir, fileName)
        if (target.exists()) return target
        return try {
            context.assets.open("models/$fileName").use { input -> target.outputStream().use { input.copyTo(it) } }
            target
        } catch (_: java.io.IOException) {
            null
        }
    }
}
