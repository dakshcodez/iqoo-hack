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
            (SELECT COUNT(*) FROM findings f WHERE f.inspectionId = i.id) AS findingCount,
            (SELECT COUNT(*) FROM findings f WHERE f.inspectionId = i.id AND f.severity = 'HIGH') AS criticalCount,
            (SELECT COUNT(DISTINCT r.id) FROM rooms r WHERE r.inspectionId = i.id AND (
                r.tagSource IS NOT NULL
                OR EXISTS (SELECT 1 FROM findings f WHERE f.roomId = r.id)
                OR EXISTS (SELECT 1 FROM tile_cells tc WHERE tc.roomId = r.id AND tc.verdict != 'UNTESTED')
                OR EXISTS (SELECT 1 FROM fixture_checks fc WHERE fc.roomId = r.id AND fc.status != 'UNTESTED')
            )) AS completedRoomCount,
            (SELECT COUNT(*) FROM promise_requirements pr WHERE pr.inspectionId = i.id AND pr.status = 'REQUIRES_MANUAL_VERIFICATION')
                + (SELECT COUNT(*) FROM fixture_checks fc WHERE fc.inspectionId = i.id AND fc.status = 'UNTESTED') AS pendingChecksCount
        FROM inspections i ORDER BY i.startedAt DESC
        """,
    )
    fun observeSummaries(): Flow<List<InspectionSummary>>
}

data class InspectionSummary(
    @androidx.room.Embedded val inspection: Inspection,
    val roomCount: Int,
    val findingCount: Int,
    val criticalCount: Int = 0,
    val completedRoomCount: Int = 0,
    val pendingChecksCount: Int = 0,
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

    /**
     * How many commissioning rows (tile recordings, PromiseCheck pages and photos, FixtureCheck
     * photos and recordings) point at a file. They share the hash-named files with findings.
     */
    @Query(
        "SELECT (SELECT COUNT(*) FROM tile_cells WHERE audioPath = :path) + " +
            "(SELECT COUNT(*) FROM promise_requirements WHERE docMediaPath = :path OR verifyMediaPath = :path) + " +
            "(SELECT COUNT(*) FROM fixture_checks WHERE photoPath = :path OR audioPath = :path)",
    )
    suspend fun countCheckReferences(path: String): Int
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

    @Query("SELECT * FROM tap_samples ORDER BY createdAt DESC")
    suspend fun listAll(): List<TapSample>

    @Query("SELECT * FROM tap_samples ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TapSample>>

    @Query("SELECT COUNT(*) FROM tap_samples WHERE label = :label")
    fun observeCount(label: TapLabel): Flow<Int>

    @Query("SELECT COUNT(DISTINCT spotId) FROM tap_samples WHERE label = :label")
    fun observeSpotCount(label: TapLabel): Flow<Int>
}

@Dao
interface TileCellDao {
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(cell: TileInspectionCell)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertAll(cells: List<TileInspectionCell>)

    @Query("SELECT * FROM tile_cells WHERE roomId = :roomId ORDER BY rowIndex, colIndex")
    fun observeForRoom(roomId: String): Flow<List<TileInspectionCell>>

    @Query("SELECT * FROM tile_cells WHERE roomId = :roomId ORDER BY rowIndex, colIndex")
    suspend fun listForRoom(roomId: String): List<TileInspectionCell>

    @Query("SELECT * FROM tile_cells WHERE inspectionId = :inspectionId ORDER BY roomId, rowIndex, colIndex")
    fun observeForInspection(inspectionId: String): Flow<List<TileInspectionCell>>

    @Query("SELECT * FROM tile_cells WHERE inspectionId = :inspectionId ORDER BY roomId, rowIndex, colIndex")
    suspend fun listForInspection(inspectionId: String): List<TileInspectionCell>

    @Query("DELETE FROM tile_cells WHERE roomId = :roomId")
    suspend fun deleteForRoom(roomId: String)
}

@Dao
interface PromiseDao {
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PromiseRequirement)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PromiseRequirement>)

    @Delete
    suspend fun delete(item: PromiseRequirement)

    @Query("SELECT * FROM promise_requirements WHERE inspectionId = :inspectionId ORDER BY roomName, itemName")
    fun observeForInspection(inspectionId: String): Flow<List<PromiseRequirement>>

    @Query("SELECT * FROM promise_requirements WHERE inspectionId = :inspectionId ORDER BY roomName, itemName")
    suspend fun listForInspection(inspectionId: String): List<PromiseRequirement>

    @Query("SELECT * FROM promise_requirements WHERE id = :id")
    suspend fun get(id: String): PromiseRequirement?
}

@Dao
interface FixtureDao {
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(item: FixtureCommissionCheck)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<FixtureCommissionCheck>)

    @Delete
    suspend fun delete(item: FixtureCommissionCheck)

    @Query("SELECT * FROM fixture_checks WHERE roomId = :roomId ORDER BY category, fixtureName")
    fun observeForRoom(roomId: String): Flow<List<FixtureCommissionCheck>>

    @Query("SELECT * FROM fixture_checks WHERE roomId = :roomId ORDER BY category, fixtureName")
    suspend fun listForRoom(roomId: String): List<FixtureCommissionCheck>

    @Query("SELECT * FROM fixture_checks WHERE inspectionId = :inspectionId ORDER BY roomId, category, fixtureName")
    fun observeForInspection(inspectionId: String): Flow<List<FixtureCommissionCheck>>

    @Query("SELECT * FROM fixture_checks WHERE inspectionId = :inspectionId ORDER BY roomId, category, fixtureName")
    suspend fun listForInspection(inspectionId: String): List<FixtureCommissionCheck>

    @Query("SELECT * FROM fixture_checks WHERE id = :id")
    suspend fun get(id: String): FixtureCommissionCheck?
}
