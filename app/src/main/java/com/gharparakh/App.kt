package com.gharparakh

import android.app.Application
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FixtureRepository
import com.gharparakh.data.GharParakhDatabase
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.MediaFileStore
import com.gharparakh.data.PromiseRepository
import com.gharparakh.data.TileMapRepository
import com.gharparakh.ml.ModelRegistry
import com.gharparakh.report.ReportService
import com.gharparakh.room3d.RoomGeometryStore
import com.gharparakh.telemetry.Telemetry

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.telemetry.start()
    }
}

/** Hand-written dependency container. Small enough that a DI framework is not worth it. */
class AppContainer(app: Application) {
    val database: GharParakhDatabase = GharParakhDatabase.create(app)
    val inspections = InspectionRepository(database, app.filesDir)
    val mediaStore = MediaFileStore(app.filesDir)
    val findings = FindingRepository(database, mediaStore)
    val tileMaps = TileMapRepository(database)
    val promises = PromiseRepository(database)
    val fixtures = FixtureRepository(database)
    val models = ModelRegistry(app)
    val telemetry = Telemetry(app)
    val reports = ReportService(app, inspections, mediaStore)
    /** Final-round 3D room shapes, one JSON file per room. */
    val roomGeometry = RoomGeometryStore(app.filesDir)
}
