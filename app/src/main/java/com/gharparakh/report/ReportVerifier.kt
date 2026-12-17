package com.gharparakh.report

import com.gharparakh.data.Hashing
import com.gharparakh.data.Hashing.toHex
import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

enum class CheckId { BUNDLE, PAYLOAD_HASH, SIGNATURE, MEDIA, ATTESTATION }
enum class CheckStatus { PASS, WARN, FAIL, SKIPPED }

/** One line of the verifier's result. [detail] is technical text (a file name, a count), not translated. */
data class Check(val id: CheckId, val status: CheckStatus, val detail: String? = null)

data class AttestationSummary(
    val securityLevel: AttestedSecurityLevel,
    val chainLength: Int,
    val requiresBiometricEveryUse: Boolean,
    val packageName: String?,
    /** The chain ends at one of Google's published attestation roots. */
    val rootIsGoogle: Boolean,
)

data class VerificationResult(
    val checks: List<Check>,
    val report: ReportJson?,
    val signature: SignatureJson?,
    val attestation: AttestationSummary?,
    /** Short SHA-256 fingerprint of the signing public key, for reading out loud. */
    val keyFingerprint: String?,
    val mediaCount: Int,
) {
    /** A report is valid when no check failed. Warnings (no hardware attestation) do not make it invalid. */
    val valid: Boolean get() = checks.none { it.status == CheckStatus.FAIL }
    val firstFailure: Check? get() = checks.firstOrNull { it.status == CheckStatus.FAIL }
}

/**
 * Verifies a bundle (ARCHITECTURE.md 5.2, "Verifier"). Pure JVM code, so it is unit-tested and
 * behaves the same on any phone. It hashes the report.json bytes it received and never re-encodes them.
 *
 * The attestation chain must end at one of Google's published roots for the hardware claim to count.
 * Not checked: Google's revocation list, which needs a network connection. The UI says so.
 */
object ReportVerifier {

    /**
     * SHA-256 of the SubjectPublicKeyInfo of each Google key attestation root, from
     * https://android.googleapis.com/attestation/root (fetched 2026-12-17): the RSA root,
     * "Key Attestation CA1" (used by remotely provisioned keys) and "PQC Key Attestation CA1".
     */
    private val GOOGLE_ROOT_KEYS = setOf(
        "feb2ea7551ee316ed4bb443c8293b884dbfdea40b603ee3e4f4a897e4580fbae",
        "3ee44512a1af2beb39c889490c60ea3f82e43f5d5a5532f5ab9419f676cd07ec",
        "448683040b314116a2de8d318812da1d14ee2102a661859d8a8750ab1e4234c1",
    )

    fun verify(bundle: BundleContents): VerificationResult {
        val checks = ArrayList<Check>()
        val reportBytes = bundle.reportBytes
        val signatureJson = bundle.signatureBytes?.let {
            runCatching { ReportJsonFormat.decodeFromString(SignatureJson.serializer(), it.decodeToString()) }.getOrNull()
        }

        // 1. The bundle has the two signed files, once each.
        val bundleProblem = when {
            reportBytes == null -> "missing ${BundleLayout.REPORT}"
            bundle.signatureBytes == null -> "missing ${BundleLayout.SIGNATURE}"
            signatureJson == null -> "unreadable ${BundleLayout.SIGNATURE}"
            signatureJson.alg != SIGNATURE_ALG -> "unsupported algorithm ${signatureJson.alg}"
            bundle.duplicateEntries.isNotEmpty() -> "duplicate entry ${bundle.duplicateEntries.sorted().first()}"
            else -> null
        }
        if (bundleProblem != null || reportBytes == null || signatureJson == null) {
            checks += Check(CheckId.BUNDLE, CheckStatus.FAIL, bundleProblem)
            CheckId.entries.drop(1).forEach { checks += Check(it, CheckStatus.SKIPPED) }
            return VerificationResult(checks, null, signatureJson, null, null, 0)
        }
        checks += Check(CheckId.BUNDLE, CheckStatus.PASS)

        // 2. The report bytes hash to the value that was signed.
        val actualHash = Hashing.sha256Hex(reportBytes)
        checks += if (actualHash == signatureJson.payloadSha256.lowercase()) {
            Check(CheckId.PAYLOAD_HASH, CheckStatus.PASS)
        } else {
            Check(CheckId.PAYLOAD_HASH, CheckStatus.FAIL, "expected ${short(signatureJson.payloadSha256)}, got ${short(actualHash)}")
        }

        // 3. The signature over the report bytes verifies with the bundled public key.
        val publicKey = runCatching { decodePublicKey(signatureJson.publicKey) }.getOrNull()
        checks += when {
            publicKey == null -> Check(CheckId.SIGNATURE, CheckStatus.FAIL, "unreadable public key")
            verifySignature(publicKey, reportBytes, signatureJson.signature) -> Check(CheckId.SIGNATURE, CheckStatus.PASS)
            else -> Check(CheckId.SIGNATURE, CheckStatus.FAIL, "signature does not match")
        }

        // 4. Every media file listed in the report is present and unchanged.
        val report = runCatching {
            ReportJsonFormat.decodeFromString(ReportJson.serializer(), reportBytes.decodeToString())
        }.getOrNull()
        val listedMedia = report?.findings?.flatMap { it.media }?.distinctBy { it.file }.orEmpty()
        checks += when {
            report == null -> Check(CheckId.MEDIA, CheckStatus.FAIL, "unreadable ${BundleLayout.REPORT}")
            else -> mediaCheck(listedMedia, bundle.mediaHashes)
        }

        // 5. Hardware attestation of the signing key, bound to this report's hash.
        val (attestationCheck, attestation) = attestationCheck(signatureJson, publicKey)
        checks += attestationCheck

        return VerificationResult(
            checks = checks,
            report = report,
            signature = signatureJson,
            attestation = attestation,
            keyFingerprint = publicKey?.let { keyFingerprint(it.encoded) },
            mediaCount = listedMedia.size,
        )
    }

    private fun mediaCheck(listed: List<ReportMedia>, present: Map<String, String>): Check {
        for (m in listed) {
            val actual = present[m.file] ?: return Check(CheckId.MEDIA, CheckStatus.FAIL, "missing ${m.file}")
            if (actual != m.sha256.lowercase()) return Check(CheckId.MEDIA, CheckStatus.FAIL, "changed ${m.file}")
        }
        return Check(CheckId.MEDIA, CheckStatus.PASS, "${listed.size}/${listed.size}")
    }

    private fun attestationCheck(sig: SignatureJson, publicKey: PublicKey?): Pair<Check, AttestationSummary?> {
        if (sig.attestationChain.isEmpty()) return Check(CheckId.ATTESTATION, CheckStatus.WARN, "no attestation") to null
        val chain = runCatching { decodeChain(sig.attestationChain) }.getOrElse {
            return Check(CheckId.ATTESTATION, CheckStatus.FAIL, "unreadable certificate chain") to null
        }
        val leaf = chain.first()
        if (publicKey == null || !leaf.publicKey.encoded.contentEquals(publicKey.encoded)) {
            return Check(CheckId.ATTESTATION, CheckStatus.FAIL, "attested key is not the signing key") to null
        }
        for (i in 0 until chain.size - 1) {
            val ok = runCatching { chain[i].verify(chain[i + 1].publicKey) }.isSuccess
            if (!ok) return Check(CheckId.ATTESTATION, CheckStatus.FAIL, "certificate ${i + 1} is not signed by the next") to null
        }
        val description = runCatching { Attestation.keyDescription(leaf) }.getOrNull()
            ?: return Check(CheckId.ATTESTATION, CheckStatus.FAIL, "no attestation record in certificate") to null
        val expectedChallenge = runCatching { hexToBytes(sig.payloadSha256) }.getOrNull()
        if (expectedChallenge == null || !MessageDigest.isEqual(description.challenge, expectedChallenge)) {
            return Check(CheckId.ATTESTATION, CheckStatus.FAIL, "attestation is for a different report") to null
        }
        val root = chain.last()
        val rootIsGoogle = runCatching { root.verify(root.publicKey) }.isSuccess &&
            Hashing.sha256Hex(root.publicKey.encoded) in GOOGLE_ROOT_KEYS
        val summary = AttestationSummary(
            securityLevel = description.attestationSecurityLevel,
            chainLength = chain.size,
            requiresBiometricEveryUse = description.requiresBiometricEveryUse,
            packageName = description.packageName,
            rootIsGoogle = rootIsGoogle,
        )
        // Without a Google root anyone could have built the chain, so the hardware claim is unproven:
        // a warning, because the report's own hash and signature checks still stand.
        val status = when {
            !rootIsGoogle -> CheckStatus.WARN
            description.attestationSecurityLevel == AttestedSecurityLevel.SOFTWARE -> CheckStatus.WARN
            else -> CheckStatus.PASS
        }
        return Check(CheckId.ATTESTATION, status, description.attestationSecurityLevel.name) to summary
    }

    fun decodePublicKey(base64: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))

    private fun verifySignature(key: PublicKey, payload: ByteArray, signatureBase64: String): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(payload)
            verify(Base64.getDecoder().decode(signatureBase64))
        }
    }.getOrDefault(false)

    private fun decodeChain(certs: List<String>): List<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        return certs.map {
            factory.generateCertificate(ByteArrayInputStream(Base64.getDecoder().decode(it))) as X509Certificate
        }
    }

    /** First 16 hex digits of SHA-256(public key), in groups of four: "3f2a 9c01 77be 4d10". */
    fun keyFingerprint(encodedKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(encodedKey).toHex().take(16).chunked(4).joinToString(" ")

    private fun short(hex: String) = hex.take(12) + "…"

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
