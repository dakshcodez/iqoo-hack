package com.gharparakh.report

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Log
import com.gharparakh.telemetry.LOG_TAG
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** A fresh key, ready to sign once the user authenticates. Pass [signature] to BiometricPrompt. */
class PreparedKey(
    val alias: String,
    val signature: Signature,
    val publicKeyBase64: String,
    val attestationChainBase64: List<String>,
    val securityLevel: String,
    val keyGenMs: Long,
)

/**
 * Per-report signing keys in Android Keystore (ARCHITECTURE.md 5.2, "Signing flow").
 *
 * Each report gets its own EC P-256 key. Every use needs strong biometric authentication, and the
 * key is attested with the report hash as the challenge, so the certificate ties this hardware key
 * to this exact report. The key is deleted after signing: the public key and chain travel in the bundle.
 *
 * UNVERIFIED per phone: key generation time, StrongBox, and whether attestation succeeds.
 */
class ReportSigner(private val context: Context) {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    fun prepare(alias: String, payloadSha256: ByteArray): PreparedKey {
        val start = SystemClock.elapsedRealtime()
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        generate(alias, payloadSha256, strongBox)
        val keyGenMs = SystemClock.elapsedRealtime() - start

        val privateKey = keyStore.getKey(alias, null) as PrivateKey
        val chain = keyStore.getCertificateChain(alias).orEmpty()
        val publicKey = keyStore.getCertificate(alias).publicKey
        val level = securityLevel(privateKey)
        Log.i(LOG_TAG, "report key generated in ${keyGenMs}ms, level=$level, strongBoxFeature=$strongBox, chain=${chain.size}")

        val signature = Signature.getInstance("SHA256withECDSA").apply { initSign(privateKey) }
        return PreparedKey(
            alias = alias,
            signature = signature,
            publicKeyBase64 = Base64.getEncoder().encodeToString(publicKey.encoded),
            attestationChainBase64 = chain.map { Base64.getEncoder().encodeToString(it.encoded) },
            securityLevel = level,
            keyGenMs = keyGenMs,
        )
    }

    fun delete(alias: String) {
        runCatching { keyStore.deleteEntry(alias) }.onFailure { Log.w(LOG_TAG, "could not delete key $alias", it) }
    }

    /** Tries StrongBox first when the phone has it, then the TEE. Without attestation only as a last resort. */
    private fun generate(alias: String, challenge: ByteArray, strongBox: Boolean) {
        val attempts = buildList {
            if (strongBox) add(true to true)
            add(false to true)
            add(false to false)
        }
        var lastError: Exception? = null
        for ((useStrongBox, attest) in attempts) {
            try {
                val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
                generator.initialize(spec(alias, challenge, useStrongBox, attest))
                generator.generateKeyPair()
                if (!attest) Log.w(LOG_TAG, "key generated WITHOUT attestation; the verifier will show a warning")
                return
            } catch (e: StrongBoxUnavailableException) {
                lastError = e
                Log.i(LOG_TAG, "StrongBox unavailable, falling back to TEE")
            } catch (e: ProviderException) {
                // Some phones fail attestation itself; the next attempt drops it.
                lastError = e
                Log.w(LOG_TAG, "key generation failed (strongBox=$useStrongBox, attest=$attest)", e)
            }
            delete(alias)
        }
        throw lastError ?: IllegalStateException("Key generation failed")
    }

    private fun spec(alias: String, challenge: ByteArray, strongBox: Boolean, attest: Boolean): KeyGenParameterSpec =
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // Timeout 0: the key needs a fresh strong-biometric authentication for every use.
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                } else {
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(-1)
                }
                if (attest) setAttestationChallenge(challenge)
                if (strongBox) setIsStrongBoxBacked(true)
            }
            .build()

    private fun securityLevel(key: PrivateKey): String = runCatching {
        val info = KeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
                else -> "UNKNOWN"
            }
        } else {
            @Suppress("DEPRECATION")
            if (info.isInsideSecureHardware) "TRUSTED_ENVIRONMENT" else "SOFTWARE"
        }
    }.getOrDefault("UNKNOWN")

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
