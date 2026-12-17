package com.gharparakh.report

import com.gharparakh.report.ReportFixtures.keyPair
import com.gharparakh.report.ReportFixtures.photoSha
import com.gharparakh.report.ReportFixtures.reportBytes
import com.gharparakh.report.ReportFixtures.roundTrip
import com.gharparakh.report.ReportFixtures.sign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ReportVerifierTest {

    private fun status(result: VerificationResult, id: CheckId) = result.checks.single { it.id == id }.status

    @Test
    fun untouchedBundleIsValid() {
        val bytes = reportBytes()
        val result = ReportVerifier.verify(roundTrip(bytes, sign(keyPair(), bytes)))

        assertTrue(result.valid)
        assertEquals(CheckStatus.PASS, status(result, CheckId.PAYLOAD_HASH))
        assertEquals(CheckStatus.PASS, status(result, CheckId.SIGNATURE))
        assertEquals(CheckStatus.PASS, status(result, CheckId.MEDIA))
        // A software key has no attestation: a warning, not a failure.
        assertEquals(CheckStatus.WARN, status(result, CheckId.ATTESTATION))
        assertEquals("Tower B, 1204", result.report?.flatLabel)
        assertEquals(1, result.mediaCount)
        assertNotNull(result.keyFingerprint)
    }

    @Test
    fun oneChangedCharacterIsCaughtByHashAndSignature() {
        val bytes = reportBytes()
        val bundle = roundTrip(bytes, sign(keyPair(), bytes))
        val edit = Tamper.changeOneCharacter(bytes)!!

        val result = ReportVerifier.verify(bundle.copy(reportBytes = edit.reportBytes))

        assertFalse(result.valid)
        assertEquals(CheckId.PAYLOAD_HASH, result.firstFailure?.id)
        assertEquals(CheckStatus.FAIL, status(result, CheckId.SIGNATURE))
        // The edited report is still readable, so the verifier can show what it claims.
        assertEquals("Uower B, 1204", result.report?.flatLabel)
    }

    @Test
    fun reportResignedWithAnotherKeyButOldHashFailsSignature() {
        val bytes = reportBytes()
        val original = sign(keyPair(), bytes)
        val forged = original.copy(signature = sign(keyPair(), bytes).signature)

        val result = ReportVerifier.verify(roundTrip(bytes, forged))

        assertFalse(result.valid)
        assertEquals(CheckId.SIGNATURE, result.firstFailure?.id)
    }

    @Test
    fun swappedPhotoIsNamed() {
        val bytes = reportBytes()
        val name = "media/$photoSha.jpg"
        val result = ReportVerifier.verify(roundTrip(bytes, sign(keyPair(), bytes), mapOf(name to "other photo".toByteArray())))

        assertFalse(result.valid)
        assertEquals(CheckId.MEDIA, result.firstFailure?.id)
        assertEquals("changed $name", result.firstFailure?.detail)
    }

    @Test
    fun missingPhotoIsNamed() {
        val bytes = reportBytes()
        val result = ReportVerifier.verify(roundTrip(bytes, sign(keyPair(), bytes), media = emptyMap()))

        assertEquals("missing media/$photoSha.jpg", result.firstFailure?.detail)
    }

    @Test
    fun missingSignatureFailsBundleCheckAndSkipsTheRest() {
        val result = ReportVerifier.verify(BundleContents(reportBytes(), null, emptyMap()))

        assertEquals(CheckId.BUNDLE, result.firstFailure?.id)
        assertTrue(result.checks.drop(1).all { it.status == CheckStatus.SKIPPED })
    }

    @Test
    fun duplicateReportEntryIsRejected() {
        val bytes = reportBytes()
        val bundle = roundTrip(bytes, sign(keyPair(), bytes)).copy(duplicateEntries = setOf(BundleLayout.REPORT))

        assertEquals(CheckId.BUNDLE, ReportVerifier.verify(bundle).firstFailure?.id)
    }

    @Test(expected = BundleFormatException::class)
    fun nonZipInputIsRejected() {
        BundleReader.read(ByteArrayInputStream("not a zip".toByteArray()))
    }
}
