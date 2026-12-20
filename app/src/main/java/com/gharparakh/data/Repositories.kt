package com.gharparakh.data

import android.os.Build
import androidx.room.withTransaction
import com.gharparakh.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class RoomTemplate(val code: String, val name: String)

/** Everything a report is built from, read in one transaction so it is consistent. */
data class InspectionSnapshot(
    val inspection: Inspection,
    val rooms: List<FlatRoom>,
    val findings: List<FindingWithEvidence>,
    val tileCells: List<TileInspectionCell> = emptyList(),
    val promiseRequirements: List<PromiseRequirement> = emptyList(),
    val fixtureChecks: List<FixtureCommissionCheck> = emptyList(),
)

data class FindingWithEvidence(
    val finding: Finding,
    val media: List<Media>,
    val measurements: List<Measurement>,
)

/**
 * [filesDir] is the app's files directory, where an inspection's evidence
 * (`inspections/<id>/`) and its signed bundles (`reports/`) live.
 */
class InspectionRepository(private val db: GharParakhDatabase, private val filesDir: File) {

    fun observeAll(): Flow<List<Inspection>> = db.inspections().observeAll()
    fun observeSummaries(): Flow<List<InspectionSummary>> = db.inspections().observeSummaries()
    fun observe(id: String): Flow<Inspection?> = db.inspections().observe(id)
    fun observeRooms(inspectionId: String): Flow<List<FlatRoom>> = db.rooms().observeForInspection(inspectionId)

    /** Creates a draft inspection with its rooms and returns its id. */
    suspend fun start(flatLabel: String, language: String, rooms: List<RoomTemplate>): String {
        val id = UUID.randomUUID().toString()
        db.withTransaction {
            db.inspections().insert(
                Inspection(
                    id = id,
                    flatLabel = flatLabel,
                    startedAt = System.currentTimeMillis(),
                    language = language,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                ),
            )
            db.rooms().insertAll(
                rooms.mapIndexed { index, room ->
                    FlatRoom(UUID.randomUUID().toString(), id, room.code, room.name, index)
                },
            )
        }
        return id
    }

    suspend fun roomByCode(inspectionId: String, code: String): FlatRoom? =
        db.rooms().findByCode(inspectionId, code)

    suspend fun snapshot(inspectionId: String): InspectionSnapshot? = db.withTransaction {
        val inspection = db.inspections().get(inspectionId) ?: return@withTransaction null
        InspectionSnapshot(
            inspection = inspection,
            rooms = db.rooms().listForInspection(inspectionId),
            findings = db.findings().listForInspection(inspectionId).map { f ->
                FindingWithEvidence(f, db.media().listForFinding(f.id), db.measurements().listForFinding(f.id))
            },
            tileCells = db.tileCells().listForInspection(inspectionId),
            promiseRequirements = db.promises().listForInspection(inspectionId),
            fixtureChecks = db.fixtures().listForInspection(inspectionId),
        )
    }

    /** Records how a room was confirmed (QR now, NFC later). Signed inspections are left unchanged. */
    suspend fun markRoomTagged(room: FlatRoom, source: TagSource) {
        db.withTransaction {
            val inspection = db.inspections().get(room.inspectionId) ?: return@withTransaction
            if (inspection.status != InspectionStatus.DRAFT || room.tagSource == source) return@withTransaction
            db.rooms().update(room.copy(tagSource = source))
        }
    }

    suspend fun latestReport(inspectionId: String): SignedReport? = db.reports().latestForInspection(inspectionId)

    /**
     * Deletes an inspection from this phone, signed or not: its rows (foreign keys cascade to
     * rooms, findings, media, measurements and reports), then its folder of photos, recordings
     * and room shapes, and its signed bundles with their PDF copies. Bundles already shared stay
     * valid: they carry their own evidence and signature. Returns false if it was already gone.
     */
    suspend fun delete(inspectionId: String): Boolean {
        val bundlePaths = db.withTransaction {
            val inspection = db.inspections().get(inspectionId) ?: return@withTransaction null
            val paths = db.reports().listForInspection(inspectionId).map { it.bundlePath }
            db.inspections().delete(inspection)
            paths
        } ?: return false
        // Rows first: if a file cannot be removed, a stray file is left, never a record without its evidence.
        withContext(Dispatchers.IO) {
            InspectionFiles.toDelete(filesDir, inspectionId, bundlePaths).forEach { it.deleteRecursively() }
        }
        return true
    }

    /** Records the signed bundle and locks the inspection. After this, findings can no longer be added. */
    suspend fun markSigned(report: SignedReport, endedAt: Long) {
        db.withTransaction {
            val inspection = checkNotNull(db.inspections().get(report.inspectionId)) { "Inspection not found" }
            check(inspection.status == InspectionStatus.DRAFT) { "Inspection is already signed" }
            db.reports().insert(report)
            db.inspections().update(inspection.copy(status = InspectionStatus.SIGNED, endedAt = endedAt))
        }
    }
}

/** Which files belong to one inspection, kept pure so it is tested on the JVM. */
object InspectionFiles {
    /**
     * The inspection's own folder, and each signed bundle with its PDF copy (`<name>.pdf` next to
     * it). Anything that would resolve outside [filesDir], such as a stored path with "..", is
     * skipped, so a bad row can never make the app delete other files.
     */
    fun toDelete(filesDir: File, inspectionId: String, bundlePaths: List<String>): List<File> {
        val root = filesDir.canonicalFile
        fun inside(f: File) = f.canonicalFile.let { it != root && it.path.startsWith(root.path + File.separator) }
        // The folder must sit directly in inspections/, so an id like ".." never names all of them.
        val inspectionsDir = File(root, "inspections").canonicalFile
        val folder = File(inspectionsDir, inspectionId).takeIf { it.canonicalFile.parentFile == inspectionsDir }
        val bundles = bundlePaths.filter { it.isNotBlank() }.flatMap { path ->
            val bundle = File(root, path)
            listOf(bundle, File(bundle.parentFile, bundle.nameWithoutExtension + ".pdf"))
        }
        return (listOfNotNull(folder) + bundles).filter(::inside).distinctBy { it.canonicalPath }
    }
}

/**
 * The one way modules add findings, so a finding and its evidence are written together.
 * Adding, editing and deleting all refuse once the inspection is signed: the signed bundle is
 * fixed, and the copy on the phone must keep matching it.
 */
class FindingRepository(private val db: GharParakhDatabase, private val mediaStore: MediaFileStore) {

    fun observeForRoom(roomId: String): Flow<List<Finding>> = db.findings().observeForRoom(roomId)
    fun observeForInspection(inspectionId: String): Flow<List<Finding>> =
        db.findings().observeForInspection(inspectionId)

    suspend fun add(finding: Finding, media: List<Media> = emptyList(), measurements: List<Measurement> = emptyList()) {
        db.withTransaction {
            val inspection = db.inspections().get(finding.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot add findings to a signed inspection" }
            db.findings().insert(finding)
            if (media.isNotEmpty()) db.media().insertAll(media)
            if (measurements.isNotEmpty()) db.measurements().insertAll(measurements)
        }
    }

    /** One finding with its evidence and measurements, or null once it is deleted. */
    fun observeWithEvidence(findingId: String): Flow<FindingWithEvidence?> =
        db.findings().observe(findingId).map { f ->
            f?.let { FindingWithEvidence(it, db.media().listForFinding(it.id), db.measurements().listForFinding(it.id)) }
        }

    /**
     * The user's review of a finding: they may correct the type, set the severity (the app never
     * sets it) and edit the note. A corrected type keeps the original in [Finding.originalType].
     * Throws IllegalStateException if the inspection is signed.
     */
    suspend fun edit(findingId: String, type: FindingType, severity: Severity?, note: String) {
        db.withTransaction {
            val finding = checkNotNull(db.findings().get(findingId)) { "Finding not found" }
            requireDraft(finding.inspectionId)
            // Remember what the app first said; forget it again if the user changes the type back.
            val first = finding.originalType ?: finding.type
            db.findings().update(
                finding.copy(type = type, severity = severity, note = note.trim(), originalType = first.takeIf { it != type }),
            )
        }
    }

    /**
     * Places the finding's pin on the floor plan (plan coordinates 0..1), or clears it with nulls.
     * Throws IllegalStateException if the inspection is signed.
     */
    suspend fun setPlan(findingId: String, x: Float?, y: Float?) {
        require((x == null) == (y == null)) { "both coordinates or neither" }
        require(x == null || (x in 0f..1f && y!! in 0f..1f)) { "plan coordinates are 0..1" }
        db.withTransaction {
            val finding = checkNotNull(db.findings().get(findingId)) { "Finding not found" }
            requireDraft(finding.inspectionId)
            db.findings().update(finding.copy(planX = x, planY = y))
        }
    }

    /**
     * Deletes a finding with its media rows and measurements (foreign keys cascade), then any
     * evidence file nothing else uses: no other finding and no tile, PromiseCheck or FixtureCheck
     * row, which share the same hash-named files. Throws IllegalStateException if the inspection is signed.
     */
    suspend fun delete(findingId: String) {
        val orphans = db.withTransaction {
            val finding = db.findings().get(findingId) ?: return@withTransaction emptyList()
            requireDraft(finding.inspectionId)
            val media = db.media().listForFinding(findingId)
            db.findings().delete(finding)
            media.filter { db.media().countWithPath(it.path) == 0 && db.media().countCheckReferences(it.path) == 0 }
        }
        orphans.forEach { mediaStore.resolve(it).delete() }
    }

    suspend fun setConfirmed(findingId: String, confirmed: Boolean) {
        db.withTransaction {
            val finding = checkNotNull(db.findings().get(findingId)) { "Finding not found" }
            requireDraft(finding.inspectionId)
            db.findings().update(
                finding.copy(
                    userConfirmed = confirmed,
                    verificationStatus = if (confirmed) "confirmed" else finding.verificationStatus,
                ),
            )
        }
    }

    private suspend fun requireDraft(inspectionId: String) {
        val inspection = db.inspections().get(inspectionId)
        check(inspection?.status == InspectionStatus.DRAFT) { "Cannot change findings of a signed inspection" }
    }
}
