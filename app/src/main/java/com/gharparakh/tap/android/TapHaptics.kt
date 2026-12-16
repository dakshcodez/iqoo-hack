package com.gharparakh.tap.android

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.gharparakh.tap.TapVerdict

/**
 * Haptic feedback for tap mode (ARCHITECTURE.md 5.1): one short tick when a tap is detected, and
 * a distinct double pulse when the result is Hollow. Uses composition primitives where the phone
 * supports them (UNVERIFIED on the iQOO Z10 and iQOO 16; the device audit checks), else simple
 * one-shot pulses.
 */
class TapHaptics(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    private val primitives: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.Composition.PRIMITIVE_CLICK) == true

    fun onTapDetected() {
        val v = vibrator ?: return
        if (primitives && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            v.vibrate(VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f).compose())
        } else {
            v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    fun onResult(verdict: TapVerdict) {
        if (verdict != TapVerdict.HOLLOW) return
        val v = vibrator ?: return
        if (primitives && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            v.vibrate(
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 90)
                    .compose()
            )
        } else {
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1))
        }
    }
}
