package com.gharparakh.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Inspection::class, FlatRoom::class, Finding::class, Media::class,
        Measurement::class, SignedReport::class, TapSample::class,
        TileInspectionCell::class, PromiseRequirement::class, FixtureCommissionCheck::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class GharParakhDatabase : RoomDatabase() {
    abstract fun inspections(): InspectionDao
    abstract fun rooms(): RoomDao
    abstract fun findings(): FindingDao
    abstract fun media(): MediaDao
    abstract fun measurements(): MeasurementDao
    abstract fun reports(): ReportDao
    abstract fun tapSamples(): TapSampleDao
    abstract fun tileCells(): TileCellDao
    abstract fun promises(): PromiseDao
    abstract fun fixtures(): FixtureDao

    companion object {
        fun create(context: Context): GharParakhDatabase =
            Room.databaseBuilder(context, GharParakhDatabase::class.java, "gharparakh.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}

/** Version 2 adds Finding.originalType (the type before the user corrected it). Keeps existing inspections. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE findings ADD COLUMN originalType TEXT")
    }
}

/**
 * Version 3 adds GharParakh 2.0 property commissioning tables (tile_cells, promise_requirements,
 * fixture_checks), commissioning metadata on findings, and physical tile metadata on tap_samples.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE findings ADD COLUMN userConfirmed INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE findings ADD COLUMN verificationStatus TEXT")
        db.execSQL("ALTER TABLE findings ADD COLUMN expectedSpec TEXT")
        db.execSQL("ALTER TABLE findings ADD COLUMN observedCondition TEXT")

        db.execSQL("ALTER TABLE tap_samples ADD COLUMN tileType TEXT NOT NULL DEFAULT 'ceramic'")
        db.execSQL("ALTER TABLE tap_samples ADD COLUMN tapPosition TEXT NOT NULL DEFAULT 'center'")
        db.execSQL("ALTER TABLE tap_samples ADD COLUMN tapForce TEXT NOT NULL DEFAULT 'medium'")
        db.execSQL("ALTER TABLE tap_samples ADD COLUMN ambientCondition TEXT NOT NULL DEFAULT 'quiet'")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tile_cells` (
                `id` TEXT NOT NULL,
                `inspectionId` TEXT NOT NULL,
                `roomId` TEXT NOT NULL,
                `gridRows` INTEGER NOT NULL,
                `gridCols` INTEGER NOT NULL,
                `rowIndex` INTEGER NOT NULL,
                `colIndex` INTEGER NOT NULL,
                `tileNumber` TEXT NOT NULL,
                `isBaseline` INTEGER NOT NULL,
                `tileType` TEXT NOT NULL,
                `tapPosition` TEXT NOT NULL,
                `tapForce` TEXT NOT NULL,
                `verdict` TEXT NOT NULL,
                `anomalyScore` REAL NOT NULL,
                `confidence` REAL NOT NULL,
                `sampleCount` INTEGER NOT NULL,
                `historyJson` TEXT NOT NULL,
                `featuresJson` TEXT,
                `audioPath` TEXT,
                `audioSha256` TEXT,
                `findingId` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`inspectionId`) REFERENCES `inspections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`roomId`) REFERENCES `rooms`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tile_cells_inspectionId` ON `tile_cells` (`inspectionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tile_cells_roomId` ON `tile_cells` (`roomId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tile_cells_roomId_rowIndex_colIndex` ON `tile_cells` (`roomId`, `rowIndex`, `colIndex`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `promise_requirements` (
                `id` TEXT NOT NULL,
                `inspectionId` TEXT NOT NULL,
                `roomId` TEXT,
                `roomName` TEXT NOT NULL,
                `itemName` TEXT NOT NULL,
                `expectedQuantity` INTEGER,
                `expectedBrand` TEXT,
                `expectedMaterial` TEXT,
                `expectedDimension` TEXT,
                `expectedFinish` TEXT,
                `installRequirement` TEXT,
                `sourceDocument` TEXT NOT NULL,
                `rawExcerpt` TEXT NOT NULL,
                `observedQuantity` INTEGER,
                `observedBrand` TEXT,
                `observedCondition` TEXT NOT NULL,
                `detectedObjects` TEXT,
                `ocrLabelText` TEXT,
                `status` TEXT NOT NULL,
                `docMediaPath` TEXT,
                `docMediaSha256` TEXT,
                `verifyMediaPath` TEXT,
                `verifyMediaSha256` TEXT,
                `findingId` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`inspectionId`) REFERENCES `inspections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_promise_requirements_inspectionId` ON `promise_requirements` (`inspectionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_promise_requirements_roomId` ON `promise_requirements` (`roomId`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `fixture_checks` (
                `id` TEXT NOT NULL,
                `inspectionId` TEXT NOT NULL,
                `roomId` TEXT NOT NULL,
                `category` TEXT NOT NULL,
                `fixtureName` TEXT NOT NULL,
                `totalPoints` INTEGER,
                `workingPoints` INTEGER,
                `status` TEXT NOT NULL,
                `brand` TEXT,
                `modelNumber` TEXT,
                `serialNumber` TEXT,
                `promisedSpec` TEXT,
                `userConfirmed` INTEGER NOT NULL,
                `notes` TEXT NOT NULL,
                `photoPath` TEXT,
                `photoSha256` TEXT,
                `audioPath` TEXT,
                `audioSha256` TEXT,
                `findingId` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`inspectionId`) REFERENCES `inspections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`roomId`) REFERENCES `rooms`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fixture_checks_inspectionId` ON `fixture_checks` (`inspectionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fixture_checks_roomId` ON `fixture_checks` (`roomId`)")
    }
}
