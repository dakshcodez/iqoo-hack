package com.gharparakh.tap.android

import android.content.Context
import android.os.Build
import com.gharparakh.tap.TapEvent
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Wav
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Labels for the taps being recorded in collection mode. */
data class CollectLabels(
    val label: String, // "solid" or "hollow"
    val spot: String,
    val surface: String,
    val tool: String,
    val position: String,
) {
    fun isValid() = label in setOf("solid", "hollow") && spot.isNotBlank() && surface.isNotBlank() && tool.isNotBlank()
}

/**
 * Data collection mode (ARCHITECTURE.md 5.1): saves every detected tap window as a WAV with a
 * row in manifest.csv, in the layout ml/tap/dataset.py reads. Files go to the app-specific
 * external folder so they can be pulled without extra permissions:
 *
 *     adb pull /sdcard/Android/data/com.gharparakh/files/tapdata/
 *
 * Recordings contain room audio, so they never leave the phone except by that explicit pull.
 */
class TapCollector(context: Context) {
    val sessionDir: File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "tapdata/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" + Build.MODEL.replace(Regex("[^A-Za-z0-9]"), ""),
    )
    private val manifest = File(sessionDir, "manifest.csv")
    var count = 0
        private set

    fun save(event: TapEvent, labels: CollectLabels): File {
        sessionDir.mkdirs()
        if (!manifest.exists()) manifest.writeText("file,label,spot,surface,tool,position,pre_samples,sample_rate,onset_index,model,p_hollow\n")
        val name = "%s_%s_%04d.wav".format(labels.label, clean(labels.spot), ++count)
        val file = File(sessionDir, name)
        file.outputStream().use { Wav.write(it, PcmAudio(event.window.sampleRate, event.window.samples)) }
        manifest.appendText(
            listOf(name, labels.label, clean(labels.spot), clean(labels.surface), clean(labels.tool), clean(labels.position),
                event.window.preSamples, event.window.sampleRate, event.window.onsetIndex,
                "${event.modelName}/${event.modelVersion}", "%.4f".format(Locale.US, event.tap.pHollow)).joinToString(",") + "\n"
        )
        return file
    }

    private fun clean(s: String) = s.trim().replace(Regex("[,_\\s]+"), "-")
}
