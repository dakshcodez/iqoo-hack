package com.gharparakh.room3d.android

import android.app.Activity
import android.content.Context
import android.util.Log
import com.gharparakh.telemetry.LOG_TAG
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import kotlinx.coroutines.delay

/** What this phone can do for AR capture. */
enum class ArAvailability {
    /** ARCore is installed and up to date. */
    READY,

    /** The phone supports ARCore, but Google Play Services for AR must be installed or updated. */
    NEEDS_INSTALL,

    /** The phone cannot run ARCore. The manual size entry is the way in. */
    UNSUPPORTED,

    /**
     * ARCore could not answer (an error, or still checking after the timeout, often when offline).
     * Not reported as unsupported: the user may still try AR, and typed sizes always work.
     */
    UNKNOWN,
}

/** The answer to an install request. */
enum class ArInstall { INSTALLED, REQUESTED, DECLINED, UNSUPPORTED, FAILED }

/**
 * Wraps ArCoreApk. ARCore is declared optional in the manifest, so every AR path starts here and
 * falls back to the typed room size when the answer is not [ArAvailability.READY].
 */
object ArSupport {

    /** Asks ARCore, waiting out its transient "still checking" answer for up to [timeoutMs]. */
    suspend fun check(context: Context, timeoutMs: Long = 4_000): ArAvailability {
        val apk = ArCoreApk.getInstance()
        var waited = 0L
        while (true) {
            val a = runCatching { apk.checkAvailability(context) }.getOrElse {
                Log.w(LOG_TAG, "ARCore availability check failed", it)
                return ArAvailability.UNKNOWN
            }
            if (!a.isTransient || waited >= timeoutMs) {
                Log.i(LOG_TAG, "ARCore availability: $a")
                return when (a) {
                    ArCoreApk.Availability.SUPPORTED_INSTALLED -> ArAvailability.READY
                    ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED, ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD -> ArAvailability.NEEDS_INSTALL
                    ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> ArAvailability.UNSUPPORTED
                    else -> ArAvailability.UNKNOWN
                }
            }
            delay(200)
            waited += 200
        }
    }

    /**
     * Asks Google Play Services for AR to install. [userRequested] is true when the user pressed the
     * AR button, false when returning to the screen after the install prompt.
     */
    fun requestInstall(activity: Activity, userRequested: Boolean): ArInstall = try {
        when (ArCoreApk.getInstance().requestInstall(activity, userRequested)) {
            ArCoreApk.InstallStatus.INSTALLED -> ArInstall.INSTALLED
            ArCoreApk.InstallStatus.INSTALL_REQUESTED -> ArInstall.REQUESTED
            null -> ArInstall.FAILED
        }
    } catch (e: UnavailableUserDeclinedInstallationException) {
        ArInstall.DECLINED
    } catch (e: UnavailableDeviceNotCompatibleException) {
        ArInstall.UNSUPPORTED
    } catch (e: Exception) {
        Log.w(LOG_TAG, "ARCore install request failed", e)
        ArInstall.FAILED
    }
}
