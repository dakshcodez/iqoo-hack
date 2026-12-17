package com.gharparakh.data

import android.os.Build
import androidx.room.withTransaction
import com.gharparakh.BuildConfig
import kotlinx.coroutines.flow.Flow
import java.util.UUID

data class RoomTemplate(val code: String, val name: String)

/** Everything a report is built from, read in one transaction so it is consistent. */
data class InspectionSnapshot(
    val inspection: Inspection,
    val rooms: List<FlatRoom>,
    val findings: List<FindingWithEvidence>,
)

data class FindingWithEvidence(
    val finding: Finding,
    val media: List<Media>,
    val measurements: List<Measurement>,
)

class InspectionRepository(private val db: GharParakhDatabase) {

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

/** The one way modules add findings, so a finding and its evidence are written together. */
class FindingRepository(private val db: GharParakhDatabase) {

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

    suspend fun update(finding: Finding) = db.findings().update(finding)
    suspend fun delete(finding: Finding) = db.findings().delete(finding)
}
