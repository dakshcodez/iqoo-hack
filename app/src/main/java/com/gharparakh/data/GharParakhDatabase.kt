package com.gharparakh.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        Inspection::class, FlatRoom::class, Finding::class, Media::class,
        Measurement::class, SignedReport::class, TapSample::class,
    ],
    version = 1,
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

    companion object {
        fun create(context: Context): GharParakhDatabase =
            Room.databaseBuilder(context, GharParakhDatabase::class.java, "gharparakh.db")
                // Prototype stage: wipe on schema change instead of writing migrations.
                // Replace with real migrations before anyone keeps real inspection data.
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
