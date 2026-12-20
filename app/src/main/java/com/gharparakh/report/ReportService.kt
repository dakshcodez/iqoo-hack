package com.gharparakh.report

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.gharparakh.BuildConfig
import com.gharparakh.data.Hashing
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.SignedReport
import com.gharparakh.room3d.Room3dFeature
import com.gharparakh.room3d.RoomGeometryStore
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.LatencyTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.security.Signature
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

enum class SignStep { BUILDING, CREATING_KEY, WAITING_FOR_USER, WRITING }

sealed interface SignOutcome {
    data class Signed(val report: SignedReport, val bundle: File, val keyGenMs: Long, val signMs: Long) : SignOutcome
    data object Cancelled : SignOutcome
    data class Failed(val message: String) : SignOutcome
}

/** Runs the signing flow of ARCHITECTURE.md 5.2 from an inspection in the database to a `.gpr` file. */
class ReportService(
    private val context: Context,
    private val inspections: InspectionRepository,
    private val mediaStore: MediaFileStore,
) {
    private val reportsDir = File(context.filesDir, "reports")

    fun bundleFile(report: SignedReport): File = File(context.filesDir, report.bundlePath)

    private val pdfLatency = LatencyTracker("report-pdf")

    /**
     * The PDF copy of a signed report, made from its own bundle the first time it is asked for
     * (ARCHITECTURE.md 5.2). It is checked against the report hash recorded at signing.
     */
    suspend fun ensurePdf(report: SignedReport): File = withContext(Dispatchers.IO) {
        val bundle = bundleFile(report)
        val pdf = ReportPdf.fileFor(bundle)
        if (!pdf.exists()) {
            pdfLatency.measure {
                ReportPdf.make(context, { bundle.inputStream() }, pdf, PdfOrigin.Signer, report.payloadSha256)
            }
            Log.i(LOG_TAG, "report PDF made in %.0f ms, %d kB".format(pdfLatency.lastMs, pdf.length() / 1024))
        }
        pdf
    }

    suspend fun sign(
        inspectionId: String,
        onStep: (SignStep) -> Unit,
        unlock: suspend (Signature) -> AuthOutcome,
        /** The SHA-256 of the exact report.json bytes about to be signed, as soon as it is known. */
        onHash: (String) -> Unit = {},
    ): SignOutcome {
        val signer = ReportSigner(context)
        val alias = "report-$inspectionId-${System.currentTimeMillis()}"
        try {
            // 1. Build report.json once. These exact bytes are hashed, signed and written.
            onStep(SignStep.BUILDING)
            val zone = ZoneId.systemDefault()
            val endedAt = System.currentTimeMillis()
            val snapshot = withContext(Dispatchers.IO) { inspections.snapshot(inspectionId)?.let(::withExistingCheckEvidence) }
                ?: return SignOutcome.Failed("Inspection not found")
            if (snapshot.inspection.status != InspectionStatus.DRAFT) return SignOutcome.Failed("Inspection is already signed")
            // Room shapes from the Final-round 3D capture. With the feature off (Round 2 release),
            // none are read, so a geometry file left by a debug install never reaches a signed report.
            val geometry = if (!Room3dFeature.enabled) emptyMap() else withContext(Dispatchers.IO) {
                RoomGeometryStore(context.filesDir).loadAll(inspectionId, snapshot.rooms.map { it.id })
            }
            val reportBytes = withContext(Dispatchers.Default) {
                ReportBuilder.encode(
                    ReportBuilder.build(snapshot, appInfo(), deviceInfo(), disclaimer(snapshot.inspection.language), endedAt, zone, geometry),
                )
            }
            val payloadHash = MessageDigest.getInstance("SHA-256").digest(reportBytes)
            val payloadHex = Hashing.sha256Hex(reportBytes)
            onHash(payloadHex)

            // 2. A fresh hardware key, attested with this report's hash as the challenge.
            onStep(SignStep.CREATING_KEY)
            val key = withContext(Dispatchers.Default) { signer.prepare(alias, payloadHash) }

            // 3. The user unlocks the key for one operation.
            onStep(SignStep.WAITING_FOR_USER)
            val unlocked = when (val outcome = unlock(key.signature)) {
                is AuthOutcome.Unlocked -> outcome.signature
                AuthOutcome.Cancelled -> return SignOutcome.Cancelled
                is AuthOutcome.Failed -> return SignOutcome.Failed(outcome.message)
            }
            val signStart = SystemClock.elapsedRealtime()
            val signatureBytes = withContext(Dispatchers.Default) {
                unlocked.update(reportBytes)
                unlocked.sign()
            }
            val signMs = SystemClock.elapsedRealtime() - signStart

            // 4. Write the bundle, then lock the inspection.
            onStep(SignStep.WRITING)
            val signedAt = System.currentTimeMillis()
            val signatureJson = SignatureJson(
                payloadSha256 = payloadHex,
                signature = Base64.getEncoder().encodeToString(signatureBytes),
                publicKey = key.publicKeyBase64,
                attestationChain = key.attestationChainBase64,
                keySecurityLevel = key.securityLevel,
                signedAt = ReportBuilder.isoTime(signedAt, zone),
            )
            val bundle = withContext(Dispatchers.IO) {
                writeBundle(snapshot.inspection.id, signedAt, zone, reportBytes, signatureJson, snapshot)
            }
            val record = SignedReport(
                id = UUID.randomUUID().toString(),
                inspectionId = inspectionId,
                bundlePath = bundle.relativeTo(context.filesDir).path,
                payloadSha256 = payloadHex,
                signedAt = signedAt,
                keySecurityLevel = key.securityLevel,
            )
            withContext(Dispatchers.IO) { inspections.markSigned(record, endedAt) }
            Log.i(LOG_TAG, "report signed: keyGen=${key.keyGenMs}ms sign=${signMs}ms bytes=${reportBytes.size} level=${key.securityLevel}")
            // The PDF copy is a convenience: if it fails, the signed bundle stands and the PDF is
            // made again when the user asks to share it.
            runCatching { ensurePdf(record) }.onFailure { Log.w(LOG_TAG, "PDF copy not made after signing", it) }
            return SignOutcome.Signed(record, bundle, key.keyGenMs, signMs)
        } catch (e: Exception) {
            Log.e(LOG_TAG, "signing failed", e)
            return SignOutcome.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            // One key, one report. The public key and certificate chain are already in the bundle.
            signer.delete(alias)
        }
    }

    private fun writeBundle(
        inspectionId: String,
        signedAt: Long,
        zone: ZoneId,
        reportBytes: ByteArray,
        signature: SignatureJson,
        snapshot: com.gharparakh.data.InspectionSnapshot,
    ): File {
        reportsDir.mkdirs()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(zone).format(java.time.Instant.ofEpochMilli(signedAt))
        val target = File(reportsDir, "GharParakh-$stamp-${inspectionId.take(4)}.${BundleLayout.EXTENSION}")
        val temp = File(reportsDir, target.name + ".tmp")
        // Finding evidence plus tile, PromiseCheck and FixtureCheck evidence, each file once: the
        // same photo can back a finding and a check, and a duplicate entry fails verification.
        val findingMedia = snapshot.findings.flatMap { it.media }.map { m ->
            BundleMediaSource(ReportBuilder.mediaEntryName(m.path)) { mediaStore.resolve(m).inputStream() }
        }
        val checkMedia = (
            snapshot.tileCells.map { it.audioPath } +
                snapshot.promiseRequirements.flatMap { listOf(it.docMediaPath, it.verifyMediaPath) } +
                snapshot.fixtureChecks.flatMap { listOf(it.photoPath, it.audioPath) }
            ).filterNotNull().filter { it.isNotBlank() }.map { path ->
            BundleMediaSource(ReportBuilder.mediaEntryName(path)) { java.io.File(context.filesDir, path).inputStream() }
        }
        val media = (findingMedia + checkMedia).distinctBy { it.entryName }
        val signatureBytes = ReportJsonFormat.encodeToString(SignatureJson.serializer(), signature).toByteArray()
        temp.outputStream().buffered().use { BundleWriter.write(it, reportBytes, signatureBytes, media) }
        check(temp.renameTo(target)) { "Could not save the report file" }
        return target
    }

    /**
     * Drops check evidence paths whose file is gone (for example a photo removed with a deleted
     * finding), so the report never lists a file the bundle cannot carry.
     */
    private fun withExistingCheckEvidence(s: com.gharparakh.data.InspectionSnapshot): com.gharparakh.data.InspectionSnapshot {
        fun ok(path: String?) = !path.isNullOrBlank() && java.io.File(context.filesDir, path).isFile
        return s.copy(
            tileCells = s.tileCells.map { if (ok(it.audioPath)) it else it.copy(audioPath = null, audioSha256 = null) },
            promiseRequirements = s.promiseRequirements.map {
                it.copy(
                    docMediaPath = it.docMediaPath.takeIf(::ok),
                    docMediaSha256 = it.docMediaSha256.takeIf { _ -> ok(it.docMediaPath) },
                    verifyMediaPath = it.verifyMediaPath.takeIf(::ok),
                    verifyMediaSha256 = it.verifyMediaSha256.takeIf { _ -> ok(it.verifyMediaPath) },
                )
            },
            fixtureChecks = s.fixtureChecks.map {
                it.copy(
                    photoPath = it.photoPath.takeIf(::ok),
                    photoSha256 = it.photoSha256.takeIf { _ -> ok(it.photoPath) },
                    audioPath = it.audioPath.takeIf(::ok),
                    audioSha256 = it.audioSha256.takeIf { _ -> ok(it.audioPath) },
                )
            },
        )
    }

    /** The honest-limits sentence, in the report's language rather than the phone's. */
    private fun disclaimer(language: String): String {
        val config = android.content.res.Configuration(context.resources.configuration)
        config.setLocale(java.util.Locale.forLanguageTag(language))
        return context.createConfigurationContext(config).getString(com.gharparakh.R.string.limit_signature)
    }

    private fun appInfo() = ReportApp(BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)

    private fun deviceInfo() = ReportDevice(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
}
