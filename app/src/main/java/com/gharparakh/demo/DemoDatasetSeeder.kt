package com.gharparakh.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.gharparakh.AppContainer
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Measurement
import com.gharparakh.data.MeasurementKind
import com.gharparakh.data.MediaKind
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.RoomTemplate
import com.gharparakh.data.Severity
import com.gharparakh.data.TagSource
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.tap.RoomTileSummary
import com.gharparakh.tap.TileMapCodec
import com.gharparakh.tap.TileScreeningVerdict
import com.gharparakh.tap.TileTapHistoryEntry
import com.gharparakh.tap.dsp.PcmAudio
import com.gharparakh.tap.dsp.Wav
import com.gharparakh.tap.soundsense.TileHeatmapBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Self-contained, one-tap DEMO / SAMPLE dataset seeder bundled inside the APK.
 *
 * Every record, image, and audio clip created by this seeder is clearly labelled
 * as synthetic DEMO / SAMPLE data so it can be walked through smoothly during a
 * video recording or presentation without external files or cloud calls.
 * NEVER cite these items as real-world accuracy benchmarks.
 */
object DemoDatasetSeeder {
    const val DEMO_FLAT_LABEL = "Flat 4B, Sunshine Heights (DEMO)"
    private const val DEMO_DOC_NAME = "Sample RERA Annexure-B (Demo)"

    suspend fun createDemoInspection(container: AppContainer, language: String = "en"): String =
        withContext(Dispatchers.IO) {
            val roomsSpec = listOf(
                RoomTemplate("LR", "Living room"),
                RoomTemplate("KT", "Kitchen"),
                RoomTemplate("BR1", "Bedroom 1"),
                RoomTemplate("BR2", "Bedroom 2"),
                RoomTemplate("BA1", "Bathroom 1"),
                RoomTemplate("BL", "Balcony"),
            )
            val inspectionId = container.inspections.start(DEMO_FLAT_LABEL, language, roomsSpec)
            val rooms = container.inspections.snapshot(inspectionId)!!.rooms
            val byCode = rooms.associateBy { it.code }
            val lr = byCode.getValue("LR")
            val kt = byCode.getValue("KT")
            val br1 = byCode.getValue("BR1")
            val br2 = byCode.getValue("BR2")
            val ba1 = byCode.getValue("BA1")
            val bl = byCode.getValue("BL")

            // Stagger timestamps over a realistic ~50-minute walkthrough
            val baseTime = System.currentTimeMillis() - 52 * 60_000L
            fun ts(minOffset: Int) = baseTime + minOffset * 60_000L

            // 1. SpatialPin: QR-tag four rooms so the floor plan & timeline show check-ins
            listOf(lr, kt, br1, ba1).forEach { container.inspections.markRoomTagged(it, TagSource.QR) }

            // 2. TapSound / SoundSense: Realistic 4x4 tile heatmaps for Kitchen & Living room
            val solidWav = synthTapWav(hollow = false)
            val hollowWav = synthTapWav(hollow = true)
            val uncertainWav = synthTapWav(hollow = false, uncertain = true)

            val kitchenCells = seedTileGrid(
                container = container,
                inspectionId = inspectionId,
                room = kt,
                solidWav = solidWav,
                hollowWav = hollowWav,
                uncertainWav = uncertainWav,
                hollowIndices = setOf(5, 6),       // T6, T7 hollow-like anomalies
                uncertainIndices = setOf(1, 10),   // T2, T11 uncertain
                untestedIndices = emptySet(),
                baseTime = ts(12),
            )
            val livingCells = seedTileGrid(
                container = container,
                inspectionId = inspectionId,
                room = lr,
                solidWav = solidWav,
                hollowWav = hollowWav,
                uncertainWav = uncertainWav,
                hollowIndices = setOf(9),          // T10 hollow-like anomaly
                uncertainIndices = setOf(3),       // T4 uncertain
                untestedIndices = setOf(12, 13, 14, 15), // leave 4 ready for live tapping
                baseTime = ts(4),
            )

            // Attach Kitchen heatmap PNG + hollow WAV as report finding
            val ktSummary = summarizeCells(kitchenCells)
            val ktMapPng = TileHeatmapBitmap.renderPng(kt.name, kitchenCells, ktSummary, "demo-sample-baseline")
            val ktFindingId = UUID.randomUUID().toString()
            val ktMapMedia = container.mediaStore.save(inspectionId, ktFindingId, MediaKind.PHOTO, "png", ktMapPng)
            val ktAudioMedia = container.mediaStore.save(inspectionId, ktFindingId, MediaKind.AUDIO, "wav", hollowWav)
            container.findings.add(
                Finding(
                    id = ktFindingId,
                    inspectionId = inspectionId,
                    roomId = kt.id,
                    type = FindingType.HOLLOW_TILE,
                    source = FindingSource.TAP,
                    confidence = 0.84f,
                    severity = Severity.MEDIUM,
                    planX = 0.44f,
                    planY = 0.56f,
                    surfaceLabel = "Tile T6, T7 (Kitchen floor)",
                    note = "[DEMO SAMPLE] 2 of 16 kitchen tiles show hollow-like ringing (12.5% anomaly rate). Verify by hand before handover.",
                    createdAt = ts(18),
                    modelName = "demo-sample",
                    modelVersion = "1",
                    userConfirmed = true,
                    verificationStatus = "screening",
                    expectedSpec = "Vitrified 600x600 full mortar bed bonding",
                    observedCondition = "Hollow-like acoustic response on T6 & T7",
                ),
                listOf(ktMapMedia, ktAudioMedia),
            )

            // Attach Living room heatmap PNG as finding
            val lrSummary = summarizeCells(livingCells)
            val lrMapPng = TileHeatmapBitmap.renderPng(lr.name, livingCells, lrSummary, "demo-sample-baseline")
            val lrFindingId = UUID.randomUUID().toString()
            val lrMapMedia = container.mediaStore.save(inspectionId, lrFindingId, MediaKind.PHOTO, "png", lrMapPng)
            container.findings.add(
                Finding(
                    id = lrFindingId,
                    inspectionId = inspectionId,
                    roomId = lr.id,
                    type = FindingType.HOLLOW_TILE,
                    source = FindingSource.TAP,
                    confidence = 0.78f,
                    severity = Severity.LOW,
                    planX = 0.62f,
                    planY = 0.35f,
                    surfaceLabel = "Tile T10 (Living room)",
                    note = "[DEMO SAMPLE] 1 hollow-like tile screening alert out of 12 tested (4 left open for live demo tap).",
                    createdAt = ts(9),
                    modelName = "demo-sample",
                    modelVersion = "1",
                    userConfirmed = true,
                    verificationStatus = "screening",
                    expectedSpec = "Vitrified 600x600 full mortar bed bonding",
                    observedCondition = "Hollow-like acoustic response on T10",
                ),
                listOf(lrMapMedia),
            )

            // 3. PromiseCheck: Contract vs Reality across all 4 states
            val switchMismatchPng = renderScenePng("Switchboard (3 of 4)", "DEMO SAMPLE: 3 switches observed\nPromised in RERA spec: 4 points", SceneKind.SWITCHBOARD)
            val switchMedia = container.mediaStore.save(inspectionId, "demo-promise-sw", MediaKind.PHOTO, "png", switchMismatchPng)
            val exhaustMissingPng = renderScenePng("Kitchen Exhaust Opening", "DEMO SAMPLE: Opening empty\nPromised: 1x 200 mm exhaust fan", SceneKind.EXHAUST_MISSING)
            val exhaustMedia = container.mediaStore.save(inspectionId, "demo-promise-ex", MediaKind.PHOTO, "png", exhaustMissingPng)

            val promises = listOf(
                promise(inspectionId, lr, "Ceiling fan", 2, 2, "Havells", "Havells", null, "MATCHED", "2x Havells fans visible and running", ts(20)),
                promise(inspectionId, kt, "Stainless steel sink", 1, 1, null, null, "Stainless steel", "REQUIRES_MANUAL_VERIFICATION", "Sink installed; steel grade (SS 304) requires invoice check", ts(21)),
                promise(inspectionId, kt, "Granite countertop", 1, 1, null, null, "Black granite", "REQUIRES_MANUAL_VERIFICATION", "Platform installed; stone grade cannot be verified from photo alone", ts(22)),
                promise(inspectionId, kt, "Electrical points", 4, 3, "Legrand", "Legrand", null, "POSSIBLE_MISMATCH", "Only 3 modular switch points observed vs 4 promised", ts(23), switchMedia.path, switchMedia.sha256),
                promise(inspectionId, kt, "Exhaust fan", 1, 0, null, null, null, "MISSING", "Wall cutout present; exhaust fan unit not installed", ts(24), exhaustMedia.path, exhaustMedia.sha256),
                promise(inspectionId, br1, "Electrical points", 5, 4, "Legrand", "Legrand", null, "POSSIBLE_MISMATCH", "4 switch points observed; check AC power point", ts(25)),
                promise(inspectionId, ba1, "Overhead shower mixer", 1, 1, "Jaquar", "Jaquar", null, "MATCHED", "Jaquar mixer logo confirmed visually", ts(26)),
                promise(inspectionId, bl, "Anti-skid floor tiles", 1, 1, null, null, "Ceramic 300x300", "REQUIRES_MANUAL_VERIFICATION", "Slip rating cannot be certified from photo alone", ts(27)),
            )
            container.promises.saveAll(inspectionId, promises)

            // Add discrepancy findings for PromiseCheck mismatches/missing items
            val pmFindId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = pmFindId,
                    inspectionId = inspectionId,
                    roomId = kt.id,
                    type = FindingType.OTHER,
                    source = FindingSource.PROMISE,
                    severity = Severity.MEDIUM,
                    planX = 0.25f,
                    planY = 0.72f,
                    surfaceLabel = "Kitchen switchboard (PromiseCheck)",
                    note = "[DEMO SAMPLE] Builder spec promised 4 modular points; 3 observed on site.",
                    createdAt = ts(24),
                    userConfirmed = true,
                    verificationStatus = "discrepancy",
                    expectedSpec = "4x modular electrical points (Legrand)",
                    observedCondition = "3 observed — possible mismatch",
                ),
                listOf(container.mediaStore.save(inspectionId, pmFindId, MediaKind.PHOTO, "png", switchMismatchPng)),
            )
            val exFindId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = exFindId,
                    inspectionId = inspectionId,
                    roomId = kt.id,
                    type = FindingType.OTHER,
                    source = FindingSource.PROMISE,
                    severity = Severity.MEDIUM,
                    planX = 0.78f,
                    planY = 0.20f,
                    surfaceLabel = "Kitchen exhaust fan (PromiseCheck)",
                    note = "[DEMO SAMPLE] 1x 200 mm exhaust fan listed in RERA spec is missing at handover.",
                    createdAt = ts(25),
                    userConfirmed = true,
                    verificationStatus = "discrepancy",
                    expectedSpec = "1x 200 mm exhaust fan",
                    observedCondition = "Missing at inspection",
                ),
                listOf(container.mediaStore.save(inspectionId, exFindId, MediaKind.PHOTO, "png", exhaustMissingPng)),
            )

            // 4. FixtureCheck: Electrical, Doors/Windows, Plumbing, Appliances (with OCR plate & audio!)
            val geyserPng = renderScenePng("Havells Water Heater", "Brand: Havells\nModel: MONZA-EC-25L\nS/N: HV2026GP10199", SceneKind.NAMEPLATE)
            val geyserMedia = container.mediaStore.save(inspectionId, "demo-fix-geyser", MediaKind.PHOTO, "png", geyserPng)
            val doorWav = synthDoorAudioWav()
            val doorMedia = container.mediaStore.save(inspectionId, "demo-fix-door", MediaKind.AUDIO, "wav", doorWav)
            val dripWav = synthWaterDripWav()
            val dripMedia = container.mediaStore.save(inspectionId, "demo-fix-drip", MediaKind.AUDIO, "wav", dripWav)

            val fixtures = listOf(
                FixtureCommissionCheck(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = lr.id,
                    category = "ELECTRICAL",
                    fixtureName = "Main modular switchboard & 6A sockets",
                    totalPoints = 6,
                    workingPoints = 6,
                    status = "WORKING",
                    brand = "Legrand",
                    promisedSpec = "6x modular switches [Legrand]",
                    userConfirmed = true,
                    notes = "[DEMO SAMPLE] All 6 closed switches tested working with plug-in tester.",
                    updatedAt = ts(30),
                ),
                FixtureCommissionCheck(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = kt.id,
                    category = "ELECTRICAL",
                    fixtureName = "16A high-load power socket switch",
                    totalPoints = 2,
                    workingPoints = 1,
                    status = "INTERMITTENT",
                    brand = "Legrand",
                    promisedSpec = "2x 16A power points",
                    userConfirmed = true,
                    notes = "[DEMO SAMPLE] Right socket flickers intermittently; reported to electrician.",
                    photoPath = switchMedia.path,
                    photoSha256 = switchMedia.sha256,
                    updatedAt = ts(32),
                ),
                FixtureCommissionCheck(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = br1.id,
                    category = "DOOR_WINDOW",
                    fixtureName = "UPVC sliding window & latch",
                    status = "DAMAGED",
                    promisedSpec = "UPVC sliding window with mesh",
                    userConfirmed = true,
                    notes = "[DEMO SAMPLE] Slight rattle on track and stiff latch; audio recorded.",
                    audioPath = doorMedia.path,
                    audioSha256 = doorMedia.sha256,
                    updatedAt = ts(34),
                ),
                FixtureCommissionCheck(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = ba1.id,
                    category = "PLUMBING",
                    fixtureName = "Wash basin mixer tap & drain",
                    status = "INTERMITTENT",
                    brand = "Jaquar",
                    promisedSpec = "Jaquar mixer tap",
                    userConfirmed = true,
                    notes = "[DEMO SAMPLE] Slow drip continues after closing tap; audio attached.",
                    audioPath = dripMedia.path,
                    audioSha256 = dripMedia.sha256,
                    updatedAt = ts(36),
                ),
                FixtureCommissionCheck(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = ba1.id,
                    category = "APPLIANCE",
                    fixtureName = "Storage water heater (geyser)",
                    status = "WORKING",
                    brand = "Havells",
                    modelNumber = "MONZA-EC-25L",
                    serialNumber = "HV2026GP10199",
                    promisedSpec = "25L geyser provision",
                    userConfirmed = true,
                    notes = "[DEMO SAMPLE] Nameplate captured via offline OCR; heats normally.",
                    photoPath = geyserMedia.path,
                    photoSha256 = geyserMedia.sha256,
                    updatedAt = ts(38),
                ),
            )
            container.fixtures.saveAll(inspectionId, fixtures)

            // SoundSense / Plumbing finding for Timeline
            val wfFindId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = wfFindId,
                    inspectionId = inspectionId,
                    roomId = ba1.id,
                    type = FindingType.OTHER,
                    source = FindingSource.SOUNDSENSE,
                    severity = Severity.MEDIUM,
                    planX = 0.35f,
                    planY = 0.60f,
                    surfaceLabel = "Basin tap & drain (WaterFlow)",
                    note = "[DEMO SAMPLE] Recorded steady flow followed by persistent slow dripping after shut-off.",
                    createdAt = ts(37),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                    expectedSpec = "Zero dripping after tap shut-off",
                    observedCondition = "Slow drip heard and visually confirmed",
                ),
                listOf(container.mediaStore.save(inspectionId, wfFindId, MediaKind.AUDIO, "wav", dripWav)),
            )

            // 5. VisionInspect findings (clearly marked experimental / DEMO SAMPLE)
            val crackPng = renderScenePng("Wall Hairline Crack (BR1)", "DEMO SAMPLE — Synthetic crack\nwith 50 mm scale marker", SceneKind.CRACK_MARKER)
            val dampPng = renderScenePng("Possible Damp Stain (BA1)", "DEMO SAMPLE — Experimental\nvisual screening only", SceneKind.DAMP)
            val flakePng = renderScenePng("Flaking Paint (Balcony)", "DEMO SAMPLE — Synthetic\npeeling paint patch", SceneKind.FLAKING)

            val vCrackId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = vCrackId,
                    inspectionId = inspectionId,
                    roomId = br1.id,
                    type = FindingType.CRACK,
                    source = FindingSource.VISION,
                    confidence = 0.89f,
                    severity = Severity.MEDIUM,
                    planX = 0.70f,
                    planY = 0.28f,
                    surfaceLabel = "North wall near window",
                    note = "[DEMO SAMPLE] Diagonal hairline plaster crack spotted; width measured with 50 mm marker.",
                    createdAt = ts(40),
                    modelName = "demo-sample-vision",
                    modelVersion = "1",
                    userConfirmed = true,
                    verificationStatus = "screening",
                ),
                listOf(container.mediaStore.save(inspectionId, vCrackId, MediaKind.PHOTO, "png", crackPng)),
                listOf(
                    Measurement(
                        id = UUID.randomUUID().toString(),
                        findingId = vCrackId,
                        kind = MeasurementKind.CRACK_WIDTH,
                        value = 1.8,
                        unit = "mm",
                        low = 1.5,
                        high = 2.1,
                        method = "demo-50mm-marker",
                    ),
                ),
            )

            val vDampId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = vDampId,
                    inspectionId = inspectionId,
                    roomId = ba1.id,
                    type = FindingType.DAMP_PATCH,
                    source = FindingSource.VISION,
                    confidence = 0.71f,
                    severity = Severity.LOW,
                    planX = 0.55f,
                    planY = 0.30f,
                    surfaceLabel = "Ceiling corner above shower",
                    note = "[DEMO SAMPLE] Possible damp patch (experimental visual screening — confirm physically with moisture meter).",
                    createdAt = ts(42),
                    modelName = "demo-sample-vision",
                    modelVersion = "1",
                    verificationStatus = "screening",
                ),
                listOf(container.mediaStore.save(inspectionId, vDampId, MediaKind.PHOTO, "png", dampPng)),
            )

            val vFlakeId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = vFlakeId,
                    inspectionId = inspectionId,
                    roomId = bl.id,
                    type = FindingType.FINISH_DEFECT,
                    source = FindingSource.VISION,
                    confidence = 0.82f,
                    severity = Severity.LOW,
                    planX = 0.45f,
                    planY = 0.48f,
                    surfaceLabel = "Balcony parapet wall",
                    note = "[DEMO SAMPLE] Minor peeling/flaking exterior paint near drain edge.",
                    createdAt = ts(44),
                    modelName = "demo-sample-vision",
                    modelVersion = "1",
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
                listOf(container.mediaStore.save(inspectionId, vFlakeId, MediaKind.PHOTO, "png", flakePng)),
            )

            // 6. GeoMeasure: Floor inclination & wall plumb readings
            val geoLrId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = geoLrId,
                    inspectionId = inspectionId,
                    roomId = lr.id,
                    type = FindingType.UNEVEN_SURFACE,
                    source = FindingSource.MEASURE,
                    severity = Severity.LOW,
                    planX = 0.30f,
                    planY = 0.40f,
                    surfaceLabel = "Living room floor center",
                    note = "[DEMO SAMPLE] Floor inclination 0.4° toward balcony drain (flip-test calibrated demo reading).",
                    createdAt = ts(46),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
                emptyList(),
                listOf(
                    Measurement(
                        id = UUID.randomUUID().toString(),
                        findingId = geoLrId,
                        kind = MeasurementKind.TILT,
                        value = 0.4,
                        unit = "°",
                        low = 0.3,
                        high = 0.5,
                        method = "demo-flip-calibrated-gravity",
                    ),
                ),
            )

            val geoKtId = UUID.randomUUID().toString()
            container.findings.add(
                Finding(
                    id = geoKtId,
                    inspectionId = inspectionId,
                    roomId = kt.id,
                    type = FindingType.UNEVEN_SURFACE,
                    source = FindingSource.MEASURE,
                    severity = Severity.LOW,
                    planX = 0.52f,
                    planY = 0.25f,
                    surfaceLabel = "Kitchen east wall plumb",
                    note = "[DEMO SAMPLE] Wall verticality 0.9° out of plumb over 1.2 m span.",
                    createdAt = ts(47),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
                emptyList(),
                listOf(
                    Measurement(
                        id = UUID.randomUUID().toString(),
                        findingId = geoKtId,
                        kind = MeasurementKind.FLATNESS,
                        value = 0.9,
                        unit = "°",
                        low = 0.7,
                        high = 1.1,
                        method = "demo-rotation-vector",
                    ),
                ),
            )

            // 7. VoiceGuide findings (English, Hinglish, Hindi)
            container.findings.add(
                Finding(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = br2.id,
                    type = FindingType.FINISH_DEFECT,
                    source = FindingSource.VOICE,
                    severity = Severity.LOW,
                    planX = 0.50f,
                    planY = 0.55f,
                    surfaceLabel = "Window sill (Voice EN)",
                    note = "[DEMO SAMPLE] \"Paint scuff and uneven putty near the Bedroom 2 window sill.\"",
                    createdAt = ts(49),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
            )
            container.findings.add(
                Finding(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = br1.id,
                    type = FindingType.CRACK,
                    source = FindingSource.VOICE,
                    severity = Severity.LOW,
                    planX = 0.28f,
                    planY = 0.65f,
                    surfaceLabel = "Wardrobe wall (Voice Hinglish)",
                    note = "[DEMO SAMPLE] \"Bedroom mein window ke paas patli crack hai.\"",
                    createdAt = ts(50),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
            )
            container.findings.add(
                Finding(
                    id = UUID.randomUUID().toString(),
                    inspectionId = inspectionId,
                    roomId = ba1.id,
                    type = FindingType.DAMP_PATCH,
                    source = FindingSource.VOICE,
                    severity = Severity.LOW,
                    planX = 0.72f,
                    planY = 0.68f,
                    surfaceLabel = "Wash basin wall (Voice Hindi)",
                    note = "[DEMO SAMPLE] \"बाथरूम में वॉश बेसिन के पास संभावित नमी का निशान।\"",
                    createdAt = ts(51),
                    userConfirmed = true,
                    verificationStatus = "confirmed",
                ),
            )

            inspectionId
        }

    private suspend fun seedTileGrid(
        container: AppContainer,
        inspectionId: String,
        room: FlatRoom,
        solidWav: ByteArray,
        hollowWav: ByteArray,
        uncertainWav: ByteArray,
        hollowIndices: Set<Int>,
        uncertainIndices: Set<Int>,
        untestedIndices: Set<Int>,
        baseTime: Long,
    ): List<TileInspectionCell> {
        val grid = container.tileMaps.ensureGrid(inspectionId, room.id, 4, 4, "Vitrified 600x600")
        val updated = grid.mapIndexed { idx, cell ->
            when {
                idx in untestedIndices -> cell
                idx in hollowIndices -> {
                    val saved = container.mediaStore.save(inspectionId, cell.id, MediaKind.AUDIO, "wav", hollowWav)
                    val hist = (0..2).map { i ->
                        TileTapHistoryEntry(
                            sampleNumber = i + 1,
                            timestampMs = baseTime + idx * 10_000L + i * 1_100L,
                            anomalyScore = 0.79 + i * 0.03,
                            decayMs = 92.0 + i * 4,
                            dominantHz = 465.0 + i * 12,
                            attackCentroidHz = 1120.0 + i * 35,
                            bandwidthHz = 310.0,
                            latencyMs = 218.0 + i * 6,
                        )
                    }
                    cell.copy(
                        verdict = TileScreeningVerdict.ACOUSTIC_ANOMALY.name,
                        anomalyScore = 0.82,
                        confidence = 0.84,
                        sampleCount = 3,
                        historyJson = TileMapCodec.encodeHistory(hist),
                        audioPath = saved.path,
                        audioSha256 = saved.sha256,
                        updatedAt = baseTime + idx * 10_000L,
                    )
                }
                idx in uncertainIndices -> {
                    val saved = container.mediaStore.save(inspectionId, cell.id, MediaKind.AUDIO, "wav", uncertainWav)
                    val hist = (0..2).map { i ->
                        TileTapHistoryEntry(
                            sampleNumber = i + 1,
                            timestampMs = baseTime + idx * 10_000L + i * 1_100L,
                            anomalyScore = 0.48 + i * 0.04,
                            decayMs = 44.0 + i * 3,
                            dominantHz = 980.0 + i * 35,
                            attackCentroidHz = 1850.0 + i * 50,
                            bandwidthHz = 520.0,
                            latencyMs = 224.0 + i * 5,
                        )
                    }
                    cell.copy(
                        verdict = TileScreeningVerdict.UNCERTAIN.name,
                        anomalyScore = 0.52,
                        confidence = 0.61,
                        sampleCount = 3,
                        historyJson = TileMapCodec.encodeHistory(hist),
                        audioPath = saved.path,
                        audioSha256 = saved.sha256,
                        updatedAt = baseTime + idx * 10_000L,
                    )
                }
                else -> {
                    val saved = container.mediaStore.save(inspectionId, cell.id, MediaKind.AUDIO, "wav", solidWav)
                    val hist = (0..2).map { i ->
                        TileTapHistoryEntry(
                            sampleNumber = i + 1,
                            timestampMs = baseTime + idx * 10_000L + i * 1_100L,
                            anomalyScore = 0.14 + i * 0.02,
                            decayMs = 16.0 + i * 1.5,
                            dominantHz = 2150.0 + i * 40,
                            attackCentroidHz = 3680.0 + i * 80,
                            bandwidthHz = 890.0,
                            latencyMs = 206.0 + i * 4,
                        )
                    }
                    cell.copy(
                        isBaseline = idx == 0,
                        verdict = TileScreeningVerdict.SOLID_BASELINE.name,
                        anomalyScore = 0.16,
                        confidence = 0.88,
                        sampleCount = 3,
                        historyJson = TileMapCodec.encodeHistory(hist),
                        audioPath = saved.path,
                        audioSha256 = saved.sha256,
                        updatedAt = baseTime + idx * 10_000L,
                    )
                }
            }
        }
        updated.forEach { container.tileMaps.saveCell(it) }
        return updated
    }

    private fun summarizeCells(cells: List<TileInspectionCell>): RoomTileSummary {
        val tested = cells.filter { it.verdict != TileScreeningVerdict.UNTESTED.name }
        return RoomTileSummary(
            totalTiles = cells.size,
            testedTiles = tested.size,
            solidCount = tested.count { it.verdict == TileScreeningVerdict.SOLID_BASELINE.name },
            uncertainCount = tested.count { it.verdict == TileScreeningVerdict.UNCERTAIN.name },
            anomalyCount = tested.count { it.verdict == TileScreeningVerdict.ACOUSTIC_ANOMALY.name },
            baselineCount = cells.count { it.isBaseline },
        )
    }

    private fun promise(
        inspectionId: String,
        room: FlatRoom,
        item: String,
        expectedQty: Int?,
        observedQty: Int?,
        expectedBrand: String?,
        observedBrand: String?,
        material: String?,
        status: String,
        observedCond: String,
        updatedAt: Long,
        verifyPath: String? = null,
        verifySha: String? = null,
    ) = PromiseRequirement(
        id = UUID.randomUUID().toString(),
        inspectionId = inspectionId,
        roomId = room.id,
        roomName = room.name,
        itemName = item,
        expectedQuantity = expectedQty,
        expectedBrand = expectedBrand,
        expectedMaterial = material,
        sourceDocument = DEMO_DOC_NAME,
        rawExcerpt = "[DEMO] ${room.name}: ${expectedQty ?: ""} ${expectedBrand.orEmpty()} ${material.orEmpty()} $item".trim(),
        observedQuantity = observedQty,
        observedBrand = observedBrand,
        observedCondition = observedCond,
        status = status,
        verifyMediaPath = verifyPath,
        verifyMediaSha256 = verifySha,
        updatedAt = updatedAt,
    )

    // --- Fast in-app synthetic audio generators (48 kHz mono PCM16 WAV) ---

    private fun synthTapWav(hollow: Boolean, uncertain: Boolean = false): ByteArray {
        val sr = 48_000
        val n = (sr * 0.45).toInt()
        val buf = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val s = when {
                hollow -> 0.72 * sin(2 * PI * 465.0 * t) * exp(-t / 0.095) +
                    0.35 * sin(2 * PI * 735.0 * t) * exp(-t / 0.070)
                uncertain -> 0.62 * sin(2 * PI * 980.0 * t) * exp(-t / 0.042) +
                    0.30 * sin(2 * PI * 1680.0 * t) * exp(-t / 0.030)
                else -> 0.65 * sin(2 * PI * 2150.0 * t) * exp(-t / 0.014) +
                    0.35 * sin(2 * PI * 3420.0 * t) * exp(-t / 0.010)
            }
            buf[i] = s.toFloat().coerceIn(-0.95f, 0.95f)
        }
        return Wav.toBytes(PcmAudio(sr, buf))
    }

    private fun synthDoorAudioWav(): ByteArray {
        val sr = 48_000
        val n = (sr * 1.4).toInt()
        val buf = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val knock = if (t < 0.25) 0.7 * sin(2 * PI * 150.0 * t) * exp(-t / 0.03) else 0.0
            val creak = if (t in 0.4..1.05) {
                val f = 330.0 + 140.0 * sin(2 * PI * 2.0 * t)
                0.35 * sin(2 * PI * f * t) * (0.5 + 0.5 * sin(2 * PI * 24.0 * t))
            } else 0.0
            val latch = if (t in 1.1..1.25) 0.6 * sin(2 * PI * 2900.0 * (t - 1.1)) * exp(-(t - 1.1) / 0.009) else 0.0
            buf[i] = (knock + creak + latch).toFloat().coerceIn(-0.95f, 0.95f)
        }
        return Wav.toBytes(PcmAudio(sr, buf))
    }

    private fun synthWaterDripWav(): ByteArray {
        val sr = 48_000
        val n = (sr * 1.6).toInt()
        val buf = FloatArray(n)
        for (dripIdx in 0..2) {
            val start = ((0.25 + dripIdx * 0.48) * sr).toInt()
            val len = (0.14 * sr).toInt()
            for (k in 0 until len) {
                if (start + k >= n) break
                val t = k.toDouble() / sr
                val f = 980.0 + 1200.0 * (1.0 - exp(-t / 0.025))
                buf[start + k] = (0.75 * sin(2 * PI * f * t) * exp(-t / 0.026)).toFloat()
            }
        }
        return Wav.toBytes(PcmAudio(sr, buf))
    }

    // --- Clean synthetic evidence scene renderer (Android Canvas -> PNG) ---

    private enum class SceneKind { SWITCHBOARD, EXHAUST_MISSING, NAMEPLATE, CRACK_MARKER, DAMP, FLAKING }

    private fun renderScenePng(title: String, caption: String, kind: SceneKind): ByteArray {
        val w = 720
        val h = 540
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(235, 232, 224))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        when (kind) {
            SceneKind.SWITCHBOARD -> {
                p.color = Color.WHITE
                c.drawRoundRect(RectF(130f, 120f, 590f, 360f), 18f, 18f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = Color.rgb(120, 120, 120)
                c.drawRoundRect(RectF(130f, 120f, 590f, 360f), 18f, 18f, p)
                p.style = Paint.Style.FILL
                for (i in 0..2) {
                    val x = 185f + i * 125f
                    p.color = Color.rgb(225, 229, 233)
                    c.drawRect(x, 180f, x + 75f, 295f, p)
                }
            }
            SceneKind.EXHAUST_MISSING -> {
                p.color = Color.rgb(65, 68, 72)
                c.drawCircle(360f, 240f, 92f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 8f; p.color = Color.rgb(180, 70, 50)
                c.drawCircle(360f, 240f, 102f, p)
                p.style = Paint.Style.FILL
            }
            SceneKind.NAMEPLATE -> {
                p.color = Color.WHITE
                c.drawRoundRect(RectF(95f, 110f, 625f, 380f), 16f, 16f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = Color.rgb(40, 55, 75)
                c.drawRoundRect(RectF(95f, 110f, 625f, 380f), 16f, 16f, p)
                p.style = Paint.Style.FILL; p.color = Color.rgb(25, 50, 90); p.textSize = 30f
                p.typeface = Typeface.DEFAULT_BOLD
                c.drawText("HAVELLS GEYSER (DEMO)", 135f, 175f, p)
                p.color = Color.rgb(35, 35, 35); p.textSize = 24f; p.typeface = Typeface.DEFAULT
                c.drawText("Model: MONZA-EC-25L", 135f, 235f, p)
                c.drawText("S/N: HV2026GP10199", 135f, 280f, p)
                c.drawText("230V AC · 50Hz · 2000W", 135f, 325f, p)
            }
            SceneKind.CRACK_MARKER -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = 7f; p.color = Color.rgb(45, 42, 38)
                val path = Path().apply {
                    moveTo(190f, 105f); lineTo(240f, 200f); lineTo(225f, 290f); lineTo(295f, 395f)
                }
                c.drawPath(path, p)
                // 50 mm square marker
                p.style = Paint.Style.FILL; p.color = Color.WHITE
                c.drawRect(420f, 160f, 575f, 315f, p)
                p.color = Color.BLACK; c.drawRect(435f, 175f, 560f, 300f, p)
                p.color = Color.WHITE; c.drawRect(460f, 200f, 535f, 275f, p)
            }
            SceneKind.DAMP -> {
                p.color = Color.rgb(200, 190, 170); c.drawOval(RectF(180f, 130f, 540f, 350f), p)
                p.color = Color.rgb(176, 164, 140); c.drawOval(RectF(240f, 170f, 480f, 315f), p)
            }
            SceneKind.FLAKING -> {
                p.color = Color.rgb(198, 190, 172)
                c.drawRect(210f, 140f, 360f, 250f, p)
                c.drawRect(310f, 210f, 470f, 330f, p)
                p.color = Color.rgb(125, 118, 102); p.style = Paint.Style.STROKE; p.strokeWidth = 4f
                c.drawRect(210f, 140f, 360f, 250f, p)
                c.drawRect(310f, 210f, 470f, 330f, p)
                p.style = Paint.Style.FILL
            }
        }

        // Amber DEMO badge banner at top
        p.color = Color.rgb(255, 240, 220)
        c.drawRoundRect(RectF(20f, 18f, w - 20f, 70f), 12f, 12f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = Color.rgb(180, 95, 20)
        c.drawRoundRect(RectF(20f, 18f, w - 20f, 70f), 12f, 12f, p)
        p.style = Paint.Style.FILL; p.color = Color.rgb(130, 50, 0); p.textSize = 22f
        p.typeface = Typeface.DEFAULT_BOLD
        c.drawText("DEMO SAMPLE · $title", 38f, 52f, p)

        // Caption strip at bottom
        p.color = Color.argb(215, 28, 32, 34)
        c.drawRect(0f, h - 105f, w.toFloat(), h.toFloat(), p)
        p.color = Color.WHITE; p.textSize = 22f; p.typeface = Typeface.DEFAULT
        caption.lines().forEachIndexed { idx, line ->
            c.drawText(line, 30f, h - 65f + idx * 32f, p)
        }

        return ByteArrayOutputStream().use { bos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 92, bos)
            bos.toByteArray()
        }
    }
}
