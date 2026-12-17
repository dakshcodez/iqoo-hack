package com.gharparakh.report

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.Signature
import kotlin.coroutines.resume

/** Whether this phone can unlock a per-use signing key. Only Class 3 (strong) biometrics can. */
enum class SigningAvailability { READY, NO_HARDWARE, NONE_ENROLLED, UNAVAILABLE }

fun signingAvailability(context: Context): SigningAvailability =
    when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> SigningAvailability.READY
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> SigningAvailability.NO_HARDWARE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> SigningAvailability.NONE_ENROLLED
        else -> SigningAvailability.UNAVAILABLE
    }

sealed interface AuthOutcome {
    /** The Signature, now unlocked for exactly one signing operation. */
    data class Unlocked(val signature: Signature) : AuthOutcome
    data object Cancelled : AuthOutcome
    data class Failed(val code: Int, val message: String) : AuthOutcome
}

/**
 * Shows the system biometric prompt bound to [signature]. The app never sees fingerprint data:
 * the secure hardware only releases the key for this one operation.
 */
suspend fun FragmentActivity.unlockForSigning(
    signature: Signature,
    title: String,
    subtitle: String,
    cancel: String,
): AuthOutcome = suspendCancellableCoroutine { cont ->
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            val unlocked = result.cryptoObject?.signature
            if (cont.isActive) {
                cont.resume(unlocked?.let(AuthOutcome::Unlocked) ?: AuthOutcome.Failed(-1, "No signature returned"))
            }
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            if (!cont.isActive) return
            val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                errorCode == BiometricPrompt.ERROR_CANCELED
            cont.resume(if (cancelled) AuthOutcome.Cancelled else AuthOutcome.Failed(errorCode, errString.toString()))
        }
        // onAuthenticationFailed (finger not recognised) is left to the system prompt, which lets the user retry.
    }
    val prompt = BiometricPrompt(this, mainExecutor, callback)
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButtonText(cancel)
        .setAllowedAuthenticators(BIOMETRIC_STRONG)
        .setConfirmationRequired(true)
        .build()
    prompt.authenticate(info, BiometricPrompt.CryptoObject(signature))
    cont.invokeOnCancellation { prompt.cancelAuthentication() }
}
