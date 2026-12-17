package com.gharparakh.tap.android

import com.gharparakh.telemetry.LOG_TAG
import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresPermission

/** What the capture session actually got, for the UI, telemetry and the device audit. */
data class CaptureInfo(
    val sampleRate: Int,
    val source: String,
    val bufferFrames: Int,
)

/**
 * Microphone capture for TapSound (ARCHITECTURE.md 5.1): mono PCM16 at 48 kHz (44.1 kHz
 * fallback), from the UNPROCESSED source when the phone says it supports it, else
 * VOICE_RECOGNITION, else MIC. Runs on its own thread at THREAD_PRIORITY_URGENT_AUDIO and hands
 * float blocks to [onBlock] on that thread; the callee must not block.
 *
 * Tied to a screen's lifecycle: call [start] when the screen shows and [stop] when it leaves.
 * Nothing records in the background.
 */
class AudioCapture(
    private val context: Context,
    private val blockFrames: Int = 480, // 10 ms at 48 kHz
    private val onBlock: (FloatArray, Int) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    var info: CaptureInfo? = null
        private set

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start(): CaptureInfo {
        check(!running) { "already running" }
        val rec = open() ?: throw IllegalStateException("no usable AudioRecord configuration")
        record = rec.first
        info = rec.second
        running = true
        rec.first.startRecording()
        thread = Thread({ loop(rec.first, rec.second.sampleRate) }, "tap-audio").apply { start() }
        Log.i(TAG, "audio capture started: ${rec.second}")
        return rec.second
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.run {
            runCatching { stop() }
            release()
        }
        record = null
    }

    private fun loop(rec: AudioRecord, sampleRate: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val shorts = ShortArray(blockFrames)
        val floats = FloatArray(blockFrames)
        while (running) {
            val n = rec.read(shorts, 0, blockFrames)
            if (n <= 0) {
                if (n < 0) Log.w(TAG, "AudioRecord.read returned $n")
                continue
            }
            for (i in 0 until n) floats[i] = shorts[i] / 32768f
            onBlock(floats, n)
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun open(): Pair<AudioRecord, CaptureInfo>? {
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = buildList {
            if (unprocessed) add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
            add(MediaRecorder.AudioSource.MIC to "MIC")
        }
        for ((source, name) in sources) for (rate in listOf(48_000, 44_100)) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val bytes = maxOf(min, blockFrames * 2 * 8)
            val rec = try {
                AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bytes)
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord $name@$rate failed: ${e.message}")
                continue
            }
            if (rec.state == AudioRecord.STATE_INITIALIZED) return rec to CaptureInfo(rate, name, bytes / 2)
            rec.release()
        }
        return null
    }

    private companion object {
        const val TAG = LOG_TAG
    }
}
