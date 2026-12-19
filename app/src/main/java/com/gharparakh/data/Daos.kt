package com.gharparakh.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface InspectionDao {
    @Insert suspend fun insert(inspection: Inspection)
    @Update suspend fun update(inspection: Inspection)

    /** Rooms, findings, media rows, measurements and report rows go with it (foreign keys cascade). */
    @Delete suspend fun delete(inspection: Inspection)

    @Query("SELECT * FROM inspections WHERE id = :id")
    suspend fun get(id: String): Inspection?

    @Query("SELECT * FROM inspections WHERE id = :id")
    fun observe(id: String): Flow<Inspection?>

    @Query("SELECT * FROM inspections ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<Inspection>>

    @Query(
        """
        SELECT i.*,
            (SELECT COUNT(*) FROM rooms r WHERE r.inspectionId = i.id) AS roomCount,
            (SELECT COUNT(*) FROM findings f WHERE f.inspectionId = i.id) AS findingCount
        FROM inspections i ORDER BY i.startedAt DESC
        """,
    )
    fun observeSummaries(): Flow<List<InspectionSummary>>
}

data class InspectionSummary(
    @androidx.room.Embedded val inspection: Inspection,
    val roomCount: Int,
    val findingCount: Int,
)

@Dao
interface RoomDao {
    @Insert suspend fun insertAll(rooms: List<FlatRoom>)
    @Update suspend fun update(room: FlatRoom)

    @Query("SELECT * FROM rooms WHERE inspectionId = :inspectionId ORDER BY position")
    fun observeForInspection(inspectionId: String): Flow<List<FlatRoom>>

    @Query("SELECT * FROM rooms WHERE inspectionId = :inspectionId ORDER BY position")
    suspend fun listForInspection(inspectionId: String): List<FlatRoom>

    @Query("SELECT * FROM rooms WHERE inspectionId = :inspectionId AND code = :code")
    suspend fun findByCode(inspectionId: String, code: String): FlatRoom?
}

@Dao
interface FindingDao {
    @Insert suspend fun insert(finding: Finding)
    @Update suspend fun update(finding: Finding)
    @Delete suspend fun delete(finding: Finding)

    @Query("SELECT * FROM findings WHERE roomId = :roomId ORDER BY createdAt DESC")
    fun observeForRoom(roomId: String): Flow<List<Finding>>

    @Query("SELECT * FROM findings WHERE inspectionId = :inspectionId ORDER BY createdAt")
    fun observeForInspection(inspectionId: String): Flow<List<Finding>>

    @Query("SELECT * FROM findings WHERE inspectionId = :inspectionId ORDER BY createdAt")
    suspend fun listForInspection(inspectionId: String): List<Finding>

    @Query("SELECT * FROM findings WHERE id = :id")
    suspend fun get(id: String): Finding?

    @Query("SELECT * FROM findings WHERE id = :id")
    fun observe(id: String): Flow<Finding?>
}

@Dao
interface MediaDao {
    @Insert suspend fun insertAll(media: List<Media>)

    @Query("SELECT * FROM media WHERE findingId = :findingId ORDER BY createdAt")
    suspend fun listForFinding(findingId: String): List<Media>

    /** How many media rows point at a file; files are named by hash, so one file can back several findings. */
    @Query("SELECT COUNT(*) FROM media WHERE path = :path")
    suspend fun countWithPath(path: String): Int
}

@Dao
interface MeasurementDao {
    @Insert suspend fun insertAll(measurements: List<Measurement>)

    @Query("SELECT * FROM measurements WHERE findingId = :findingId")
    suspend fun listForFinding(findingId: String): List<Measurement>
}

@Dao
interface ReportDao {
    @Insert suspend fun insert(report: SignedReport)

    @Query("SELECT * FROM reports WHERE inspectionId = :inspectionId ORDER BY signedAt DESC LIMIT 1")
    suspend fun latestForInspection(inspectionId: String): SignedReport?

    @Query("SELECT * FROM reports WHERE inspectionId = :inspectionId")
    suspend fun listForInspection(inspectionId: String): List<SignedReport>
}

@Dao
interface TapSampleDao {
    @Insert suspend fun insert(sample: TapSample)

    @Query("SELECT * FROM tap_samples ORDER BY createdAt")
    suspend fun listAll(): List<TapSample>

    @Query("SELECT COUNT(*) FROM tap_samples WHERE label = :label")
    fun observeCount(label: TapLabel): Flow<Int>
}
