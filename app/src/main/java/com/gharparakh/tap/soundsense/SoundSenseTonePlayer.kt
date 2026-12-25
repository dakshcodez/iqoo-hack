package com.gharparakh.tap.soundsense

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays a short, controlled stereo acoustic sweep (400 Hz -> 2400 Hz, 180 ms, left-then-right stereo
 * balance) through the device's speakers for optional controlled enclosure/drain acoustic checks
 * in SoundSense (Phase 6). Pure PCM synthesis; no external audio assets needed.
 */
object SoundSenseTonePlayer {
    private const val SAMPLE_RATE = 48_000

    suspend fun playControlledStereoSweep(durationMs: Int = 220) = withContext(Dispatchers.IO) {
        val frames = SAMPLE_RATE * durationMs / 1000
        val pcm = ShortArray(frames * 2) // interleaved L, R
        val f0 = 420.0
        val f1 = 2_400.0
        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / frames
            // Hann fade envelope to avoid speaker click transients
            val env = 0.5 * (1.0 - kotlin.math.cos(2.0 * PI * progress))
            // Instantaneous phase of linear chirp from f0 to f1
            val durationS = durationMs / 1000.0
            val phase = 2.0 * PI * (f0 * t + 0.5 * (f1 - f0) * t * t / durationS)
            val sample = (sin(phase) * env * 0.65 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            // Pan slightly left in first half, right in second half to exercise stereo speakers
            val leftGain = if (progress < 0.5) 1.0 else 0.6
            val rightGain = if (progress < 0.5) 0.6 else 1.0
            pcm[i * 2] = (sample * leftGain).toInt().toShort()
            pcm[i * 2 + 1] = (sample * rightGain).toInt().toShort()
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            kotlinx.coroutines.delay(durationMs.toLong() + 80L)
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
        }
    }
}
