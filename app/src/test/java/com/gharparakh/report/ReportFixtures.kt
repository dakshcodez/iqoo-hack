package com.gharparakh.report

import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FindingWithEvidence
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Hashing
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionSnapshot
import com.gharparakh.data.Measurement
import com.gharparakh.data.MeasurementKind
import com.gharparakh.data.Media
import com.gharparakh.data.MediaKind
import com.gharparakh.data.Severity
import com.gharparakh.data.TagSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.ZoneId
import java.util.Base64

/** Test data and a software stand-in for the Keystore signer. */
object ReportFixtures {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    val photo = "photo bytes".toByteArray()
    val photoSha = Hashing.sha256Hex(photo)

    fun snapshot(): InspectionSnapshot {
        val inspection = Inspection("insp-1", "Tower B, 1204", 1_766_000_000_000, language = "en", appVersion = "0.1.0", deviceModel = "test")
        val rooms = listOf(
            FlatRoom("r1", "insp-1", "BR2", "Bedroom 2", 0, tagSource = TagSource.QR),
            FlatRoom("r2", "insp-1", "KIT", "Kitchen", 1),
        )
        val finding = Finding(
            id = "f1", inspectionId = "insp-1", roomId = "r1", type = FindingType.HOLLOW_TILE, source = FindingSource.TAP,
            confidence = 0.82f, severity = Severity.MEDIUM, planX = 0.31f, planY = 0.64f, surfaceLabel = "north wall",
            note = "near window", createdAt = 1_766_000_100_000, modelName = "tap-rule", modelVersion = "1",
        )
        val media = Media("m1", "f1", MediaKind.PHOTO, "inspections/insp-1/media/$photoSha.jpg", photoSha, 1_766_000_100_500)
        val measurement = Measurement("x1", "f1", MeasurementKind.CRACK_WIDTH, 1.4, "mm", 1.0, 1.9, "aruco-v1")
        return InspectionSnapshot(inspection, rooms, listOf(FindingWithEvidence(finding, listOf(media), listOf(measurement))))
    }

    fun reportBytes(): ByteArray = ReportBuilder.encode(
        ReportBuilder.build(
            snapshot(),
            ReportApp("com.gharparakh", "0.1.0", 1),
            ReportDevice("vivo", "I2407", "16", 36),
            "A signature proves this report was not changed after signing.",
            endedAtMs = 1_766_000_900_000,
            zone = zone,
        ),
    )

    fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    fun sign(keys: KeyPair, payload: ByteArray): SignatureJson {
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(payload)
            sign()
        }
        return SignatureJson(
            payloadSha256 = Hashing.sha256Hex(payload),
            signature = Base64.getEncoder().encodeToString(sig),
            publicKey = Base64.getEncoder().encodeToString(keys.public.encoded),
            keySecurityLevel = "SOFTWARE",
            signedAt = "2026-12-17T15:30:00+05:30",
        )
    }

    /** Writes a bundle with [BundleWriter] and reads it back with [BundleReader], as the two phones would. */
    fun roundTrip(
        reportBytes: ByteArray,
        signature: SignatureJson,
        media: Map<String, ByteArray> = mapOf("media/$photoSha.jpg" to photo),
    ): BundleContents {
        val out = ByteArrayOutputStream()
        val sigBytes = ReportJsonFormat.encodeToString(SignatureJson.serializer(), signature).toByteArray()
        BundleWriter.write(out, reportBytes, sigBytes, media.map { (name, bytes) -> BundleMediaSource(name) { ByteArrayInputStream(bytes) } })
        return BundleReader.read(ByteArrayInputStream(out.toByteArray()))
    }
}
