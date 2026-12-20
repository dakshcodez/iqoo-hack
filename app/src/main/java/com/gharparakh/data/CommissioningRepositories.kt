package com.gharparakh.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/**
 * Repositories for GharParakh 2.0 Property Commissioning:
 * - [TileMapRepository]: Acoustic Tile Integrity Mapping (Phase 3.3)
 * - [PromiseRepository]: PromiseCheck Contract-vs-Reality AI (Phase 4)
 * - [FixtureRepository]: FixtureCheck Guided Property Commissioning (Phase 5)
 *
 * All write operations check that the inspection is still in [InspectionStatus.DRAFT] so signed
 * inspections remain cryptographically immutable.
 */
class TileMapRepository(private val db: GharParakhDatabase) {
    fun observeRoomTiles(roomId: String): Flow<List<TileInspectionCell>> = db.tileCells().observeForRoom(roomId)
    fun observeInspectionTiles(inspectionId: String): Flow<List<TileInspectionCell>> = db.tileCells().observeForInspection(inspectionId)


    suspend fun listRoomTiles(roomId: String): List<TileInspectionCell> = db.tileCells().listForRoom(roomId)

    suspend fun ensureGrid(inspectionId: String, roomId: String, rows: Int = 4, cols: Int = 4, tileType: String = "Vitrified 600x600"): List<TileInspectionCell> {
        val existing = db.tileCells().listForRoom(roomId)
        if (existing.isNotEmpty() && existing.first().gridRows == rows && existing.first().gridCols == cols) {
            return existing
        }
        return db.withTransaction {
            val inspection = db.inspections().get(inspectionId)
            if (inspection?.status != InspectionStatus.DRAFT) return@withTransaction existing
            val byPos = existing.associateBy { it.rowIndex to it.colIndex }
            db.tileCells().deleteForRoom(roomId)
            val cells = buildList {
                var num = 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val code = "T${num++}"
                        val old = byPos[r to c]
                        add(
                            old?.copy(gridRows = rows, gridCols = cols, tileNumber = code) ?: TileInspectionCell(
                                id = "$roomId-$r-$c",
                                inspectionId = inspectionId,
                                roomId = roomId,
                                gridRows = rows,
                                gridCols = cols,
                                rowIndex = r,
                                colIndex = c,
                                tileNumber = code,
                                tileType = tileType,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
            db.tileCells().upsertAll(cells)
            cells
        }
    }

    suspend fun saveCell(cell: TileInspectionCell) {
        db.withTransaction {
            val inspection = db.inspections().get(cell.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify tile map of a signed inspection" }
            db.tileCells().upsert(cell.copy(updatedAt = System.currentTimeMillis()))
        }
    }
}

class PromiseRepository(private val db: GharParakhDatabase) {
    fun observeForInspection(inspectionId: String): Flow<List<PromiseRequirement>> =
        db.promises().observeForInspection(inspectionId)

    suspend fun get(id: String): PromiseRequirement? = db.promises().get(id)

    suspend fun listForInspection(inspectionId: String): List<PromiseRequirement> =
        db.promises().listForInspection(inspectionId)

    suspend fun saveAll(inspectionId: String, items: List<PromiseRequirement>) {
        db.withTransaction {
            val inspection = db.inspections().get(inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify specifications of a signed inspection" }
            db.promises().upsertAll(items)
        }
    }

    suspend fun save(item: PromiseRequirement) {
        db.withTransaction {
            val inspection = db.inspections().get(item.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify specifications of a signed inspection" }
            db.promises().upsert(item.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun delete(item: PromiseRequirement) {
        db.withTransaction {
            val inspection = db.inspections().get(item.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify specifications of a signed inspection" }
            db.promises().delete(item)
        }
    }
}

class FixtureRepository(private val db: GharParakhDatabase) {
    fun observeForRoom(roomId: String): Flow<List<FixtureCommissionCheck>> =
        db.fixtures().observeForRoom(roomId)

    fun observeForInspection(inspectionId: String): Flow<List<FixtureCommissionCheck>> =
        db.fixtures().observeForInspection(inspectionId)

    suspend fun listForRoom(roomId: String): List<FixtureCommissionCheck> =
        db.fixtures().listForRoom(roomId)

    suspend fun get(id: String): FixtureCommissionCheck? = db.fixtures().get(id)

    suspend fun saveAll(inspectionId: String, items: List<FixtureCommissionCheck>) {
        db.withTransaction {
            val inspection = db.inspections().get(inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify fixture checks of a signed inspection" }
            db.fixtures().upsertAll(items)
        }
    }

    suspend fun save(item: FixtureCommissionCheck) {
        db.withTransaction {
            val inspection = db.inspections().get(item.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify fixture checks of a signed inspection" }
            db.fixtures().upsert(item.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun delete(item: FixtureCommissionCheck) {
        db.withTransaction {
            val inspection = db.inspections().get(item.inspectionId)
            check(inspection?.status == InspectionStatus.DRAFT) { "Cannot modify fixture checks of a signed inspection" }
            db.fixtures().delete(item)
        }
    }
}
