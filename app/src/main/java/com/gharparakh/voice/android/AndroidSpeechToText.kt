package com.gharparakh.voice.android

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.gharparakh.telemetry.LOG_TAG

/** Speech-to-text behind one interface, so Vosk or whisper.cpp can replace Android's recogniser later. */
interface SpeechToText {
    sealed interface Event {
        data object Ready : Event
        data class Partial(val text: String) : Event
        /** [latencyMs] is from the end of speech to the final result. */
        data class Final(val text: String, val latencyMs: Long?) : Event
        data class Error(val code: Int, val message: String) : Event
    }

    /** Which recogniser is in use, for the UI: on-device or "prefer offline". */
    val mode: String

    fun start(languageTag: String, onEvent: (Event) -> Unit)
    fun stop()
    fun release()
}

/**
 * Android's own recogniser. Uses the on-device recogniser (API 31+) when the phone has one, so
 * audio never leaves the phone. Otherwise asks the default recogniser to prefer offline; whether a
 * given phone honours that without a downloaded language pack is UNVERIFIED, and the app has no
 * INTERNET permission of its own. If neither works, the screen's text field is the fallback.
 * Must be created and called on the main thread (SpeechRecognizer requires it).
 */
class AndroidSpeechToText(private val context: Context) : SpeechToText {

    private val onDevice: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override val mode: String = when {
        onDevice -> MODE_ON_DEVICE
        SpeechRecognizer.isRecognitionAvailable(context) -> MODE_PREFER_OFFLINE
        else -> MODE_NONE
    }

    val available: Boolean get() = mode != MODE_NONE

    private var recognizer: SpeechRecognizer? = null
    private var speechEndAt: Long? = null

    override fun start(languageTag: String, onEvent: (SpeechToText.Event) -> Unit) {
        if (!available) {
            onEvent(SpeechToText.Event.Error(-1, "no recogniser"))
            return
        }
        val r = recognizer ?: create().also { recognizer = it }
        speechEndAt = null
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = onEvent(SpeechToText.Event.Ready)
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { speechEndAt = SystemClock.elapsedRealtime() }
            override fun onError(error: Int) = onEvent(SpeechToText.Event.Error(error, errorName(error)))
            override fun onPartialResults(partialResults: Bundle?) {
                best(partialResults)?.let { onEvent(SpeechToText.Event.Partial(it)) }
            }
            override fun onResults(results: Bundle?) {
                val latency = speechEndAt?.let { SystemClock.elapsedRealtime() - it }
                Log.i(LOG_TAG, "voice stt final mode=$mode latency=${latency}ms")
                onEvent(SpeechToText.Event.Final(best(results).orEmpty(), latency))
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        r.startListening(intent)
    }

    override fun stop() {
        recognizer?.stopListening()
    }

    override fun release() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun create(): SpeechRecognizer =
        if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)

    private fun best(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    companion object {
        const val MODE_ON_DEVICE = "on-device"
        const val MODE_PREFER_OFFLINE = "prefer-offline"
        const val MODE_NONE = "none"

        fun errorName(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network (no offline pack?)"
            SpeechRecognizer.ERROR_AUDIO -> "audio"
            SpeechRecognizer.ERROR_NO_MATCH -> "no match"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "permission"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language pack not downloaded"
            else -> "error $code"
        }
    }
}
