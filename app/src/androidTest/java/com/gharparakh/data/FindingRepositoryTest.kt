package com.gharparakh.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Review edits and deletes on a real (in-memory) Room database, on a device or emulator. */
@RunWith(AndroidJUnit4::class)
class FindingRepositoryTest {
    private lateinit var db: GharParakhDatabase
    private lateinit var dir: File
    private lateinit var media: MediaFileStore
    private lateinit var findings: FindingRepository
    private lateinit var inspections: InspectionRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, GharParakhDatabase::class.java).build()
        dir = File(context.cacheDir, "finding-test-${UUID.randomUUID()}").apply { mkdirs() }
        media = MediaFileStore(dir)
        findings = FindingRepository(db, media)
        inspections = InspectionRepository(db, dir)
    }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private suspend fun newInspection(): Pair<String, String> {
        val id = inspections.start("Test flat", "en", listOf(RoomTemplate("BR1", "Bedroom 1")))
        return id to db.rooms().listForInspection(id).single().id
    }

    private fun finding(inspectionId: String, roomId: String) = Finding(
        id = UUID.randomUUID().toString(),
        inspectionId = inspectionId,
        roomId = roomId,
        type = FindingType.OTHER,
        source = FindingSource.VISION,
        confidence = 0.8f,
        note = "from the camera",
        createdAt = System.currentTimeMillis(),
    )

    private suspend fun sign(inspectionId: String) =
        inspections.markSigned(SignedReport("r-$inspectionId", inspectionId, "x.gpr", "00", 1L, "TRUSTED_ENVIRONMENT"), 1L)

    @Test
    fun editSetsTypeSeverityAndTrimmedNote() = runTest {
        val (inspectionId, roomId) = newInspection()
        val f = finding(inspectionId, roomId)
        findings.add(f)

        findings.edit(f.id, FindingType.CRACK, Severity.HIGH, "  near the window  ")

        val saved = findings.observeWithEvidence(f.id).first()!!.finding
        assertEquals(FindingType.CRACK, saved.type)
        assertEquals(Severity.HIGH, saved.severity)
        assertEquals("near the window", saved.note)
        assertEquals(f.confidence, saved.confidence)
    }

    @Test
    fun correctedTypeKeepsTheOriginalUntilChangedBack() = runTest {
        val (inspectionId, roomId) = newInspection()
        val f = finding(inspectionId, roomId).copy(type = FindingType.HOLLOW_TILE, source = FindingSource.TAP)
        findings.add(f)

        findings.edit(f.id, FindingType.CRACK, null, "")
        findings.edit(f.id, FindingType.DAMP_PATCH, null, "")
        assertEquals(FindingType.HOLLOW_TILE, findings.observeWithEvidence(f.id).first()!!.finding.originalType)

        findings.edit(f.id, FindingType.HOLLOW_TILE, null, "")
        assertNull(findings.observeWithEvidence(f.id).first()!!.finding.originalType)
    }

    @Test
    fun deleteRemovesRowsAndOnlyUnsharedFiles() = runTest {
        val (inspectionId, roomId) = newInspection()
        val a = finding(inspectionId, roomId)
        val b = finding(inspectionId, roomId)
        // One capture can back two findings (crack and possible damp): same photo, one file.
        val shared = byteArrayOf(1, 2, 3)
        val own = byteArrayOf(4, 5, 6)
        val aShared = media.save(inspectionId, a.id, MediaKind.PHOTO, "jpg", shared)
        val aOwn = media.save(inspectionId, a.id, MediaKind.OVERLAY, "png", own)
        val bShared = media.save(inspectionId, b.id, MediaKind.PHOTO, "jpg", shared)
        findings.add(a, listOf(aShared, aOwn))
        findings.add(b, listOf(bShared))

        findings.delete(a.id)

        assertNull(findings.observeWithEvidence(a.id).first())
        assertFalse("overlay only a used should be gone", media.resolve(aOwn).exists())
        assertTrue("photo b still uses should stay", media.resolve(bShared).exists())
        assertEquals(1, db.media().listForFinding(b.id).size)
    }

    @Test
    fun signedInspectionRefusesEditAndDelete() = runTest {
        val (inspectionId, roomId) = newInspection()
        val f = finding(inspectionId, roomId)
        val photo = media.save(inspectionId, f.id, MediaKind.PHOTO, "jpg", byteArrayOf(9))
        findings.add(f, listOf(photo))
        sign(inspectionId)

        try {
            findings.edit(f.id, FindingType.CRACK, Severity.LOW, "changed")
            fail("edit should be refused")
        } catch (_: IllegalStateException) {
        }
        try {
            findings.delete(f.id)
            fail("delete should be refused")
        } catch (_: IllegalStateException) {
        }

        val after = findings.observeWithEvidence(f.id).first()!!
        assertEquals(f.copy(), after.finding)
        assertTrue(media.resolve(photo).exists())
    }

    @Test
    fun deletingAFindingKeepsAFileAFixtureCheckStillUses() = runTest {
        val (inspectionId, roomId) = newInspection()
        val f = finding(inspectionId, roomId)
        val photo = media.save(inspectionId, f.id, MediaKind.PHOTO, "jpg", "nameplate".toByteArray())
        findings.add(f, listOf(photo))
        FixtureRepository(db).save(
            FixtureCommissionCheck(
                id = "x1", inspectionId = inspectionId, roomId = roomId, category = "APPLIANCE", fixtureName = "Chimney",
                photoPath = photo.path, photoSha256 = photo.sha256,
            ),
        )

        findings.delete(f.id)

        assertTrue(media.resolve(photo).exists())
        assertEquals(1, db.media().countCheckReferences(photo.path))
    }
}
