package com.gharparakh.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// Room stores enums by name. Renaming an enum constant is a schema change.

enum class InspectionStatus { DRAFT, SIGNED }
enum class TagSource { NFC, QR, MANUAL }
enum class FindingType { CRACK, HOLLOW_TILE, DAMP_PATCH, UNEVEN_SURFACE, FINISH_DEFECT, OTHER }
enum class Severity { LOW, MEDIUM, HIGH }
enum class FindingSource { VISION, TAP, VOICE, MANUAL, MEASURE, PROMISE, FIXTURE, SOUNDSENSE }
enum class MediaKind { PHOTO, OVERLAY, AUDIO, PLAN }
enum class MeasurementKind { CRACK_WIDTH, TILT, FLATNESS }
enum class TapLabel { SOLID, HOLLOW }

/** One visit to one flat. Read-only once [status] is SIGNED. Times are epoch milliseconds. */
@Entity(tableName = "inspections")
data class Inspection(
    @PrimaryKey val id: String,
    val flatLabel: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** BCP 47 tag of the report language, "en" or "hi". */
    val language: String,
    val appVersion: String,
    val deviceModel: String,
    val status: InspectionStatus = InspectionStatus.DRAFT,
)

/** A room inside an inspected flat. Named FlatRoom to avoid clashing with androidx.room.Room. */
@Entity(
    tableName = "rooms",
    foreignKeys = [ForeignKey(Inspection::class, ["id"], ["inspectionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("inspectionId"), Index(value = ["inspectionId", "code"], unique = true)],
)
data class FlatRoom(
    @PrimaryKey val id: String,
    val inspectionId: String,
    /** Short code that room tags carry, for example "BR2". */
    val code: String,
    val name: String,
    val position: Int,
    val tagSource: TagSource? = null,
    val floorPlanPath: String? = null,
)

/**
 * One defect at one place. This is the shared contract between modules:
 * change it only after both owners agree (see CLAUDE.md, "Working together in git").
 */
@Entity(
    tableName = "findings",
    foreignKeys = [ForeignKey(FlatRoom::class, ["id"], ["roomId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("roomId"), Index("inspectionId")],
)
data class Finding(
    @PrimaryKey val id: String,
    val inspectionId: String,
    val roomId: String,
    val type: FindingType,
    val source: FindingSource,
    /** Model probability for the reported class, 0..1. Null for manual findings. */
    val confidence: Float? = null,
    /** Set by the user. The app may suggest a value but never finalises it. */
    val severity: Severity? = null,
    /** Pin position on the floor plan, normalised 0..1. */
    val planX: Float? = null,
    val planY: Float? = null,
    /** Free text such as "north wall". */
    val surfaceLabel: String? = null,
    val note: String = "",
    val createdAt: Long,
    val modelName: String? = null,
    val modelVersion: String? = null,
    /**
     * The type the app first recorded, kept when the user corrects the type, so the report shows
     * both: what the model or tool said and what the user changed it to. Null if never changed.
     */
    val originalType: FindingType? = null,
    /** True once the inspector explicitly confirmed this finding during commissioning or review. */
    val userConfirmed: Boolean = false,
    /** Commissioning verification status (e.g. "screening", "confirmed", "discrepancy", "manual_verification"). */
    val verificationStatus: String? = null,
    /** Expected builder specification (for PromiseCheck / FixtureCheck discrepancies). */
    val expectedSpec: String? = null,
    /** Observed actual condition in the flat (for PromiseCheck / FixtureCheck / commissioning). */
    val observedCondition: String? = null,
)

/** Evidence file attached to a finding. [path] is relative to the app's files directory. */
@Entity(
    tableName = "media",
    foreignKeys = [ForeignKey(Finding::class, ["id"], ["findingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("findingId")],
)
data class Media(
    @PrimaryKey val id: String,
    val findingId: String,
    val kind: MediaKind,
    val path: String,
    /** Lowercase hex SHA-256 of the file bytes. */
    val sha256: String,
    val createdAt: Long,
)

/** A number with its uncertainty range, for example a crack width of 1.4 mm (1.0 to 1.9). */
@Entity(
    tableName = "measurements",
    foreignKeys = [ForeignKey(Finding::class, ["id"], ["findingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("findingId")],
)
data class Measurement(
    @PrimaryKey val id: String,
    val findingId: String,
    val kind: MeasurementKind,
    val value: Double,
    val unit: String,
    val low: Double,
    val high: Double,
    val method: String,
)

/** A signed report bundle produced from an inspection. */
@Entity(
    tableName = "reports",
    foreignKeys = [ForeignKey(Inspection::class, ["id"], ["inspectionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("inspectionId")],
)
data class SignedReport(
    @PrimaryKey val id: String,
    val inspectionId: String,
    val bundlePath: String,
    val payloadSha256: String,
    val signedAt: Long,
    val keySecurityLevel: String,
)

/** A recorded tap from the data collection / tile labelling workflow, used to train TapSound. */
@Entity(tableName = "tap_samples")
data class TapSample(
    @PrimaryKey val id: String,
    val label: TapLabel? = null,
    /** Physical tile / spot identity so train and validation splits separate by physical sample (no leakage). */
    val spotId: String,
    val surface: String,
    val tool: String,
    val wavPath: String,
    val featuresJson: String? = null,
    val createdAt: Long,
    val tileType: String = "ceramic",
    val tapPosition: String = "center",
    val tapForce: String = "medium",
    val ambientCondition: String = "quiet",
)

/** One numbered tile in a room's Acoustic Tile Integrity Map (Phase 3.3). */
@Entity(
    tableName = "tile_cells",
    foreignKeys = [
        ForeignKey(Inspection::class, ["id"], ["inspectionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(FlatRoom::class, ["id"], ["roomId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("inspectionId"), Index("roomId"), Index(value = ["roomId", "rowIndex", "colIndex"], unique = true)],
)
data class TileInspectionCell(
    @PrimaryKey val id: String,
    val inspectionId: String,
    val roomId: String,
    val gridRows: Int,
    val gridCols: Int,
    val rowIndex: Int,
    val colIndex: Int,
    /** Human-readable tile number, e.g. "T1" .. "T16". */
    val tileNumber: String,
    /** True when the user marked this tested tile as a solid reference baseline for the room. */
    val isBaseline: Boolean = false,
    val tileType: String = "Vitrified 600x600",
    val tapPosition: String = "Center",
    val tapForce: String = "Medium",
    /** UNTESTED, SOLID_BASELINE, UNCERTAIN, or ACOUSTIC_ANOMALY. */
    val verdict: String = "UNTESTED",
    /** Aggregated hollow-like anomaly score in [0, 1]. */
    val anomalyScore: Double = 0.0,
    /** Aggregated confidence in [0, 1]. */
    val confidence: Double = 0.0,
    val sampleCount: Int = 0,
    /** JSON array of per-tap history entries (timestamp, score, decayMs, dominantHz, bandwidthHz). */
    val historyJson: String = "[]",
    /** JSON object of median extracted acoustic features for baseline comparison. */
    val featuresJson: String? = null,
    /** Relative path in filesDir to the latest 48 kHz WAV recording for playback and report bundle. */
    val audioPath: String? = null,
    val audioSha256: String? = null,
    /** Linked Finding id when exported to the room's findings. */
    val findingId: String? = null,
    val updatedAt: Long = 0L,
)

/** One builder specification item extracted and verified in PromiseCheck (Phase 4). */
@Entity(
    tableName = "promise_requirements",
    foreignKeys = [ForeignKey(Inspection::class, ["id"], ["inspectionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("inspectionId"), Index("roomId")],
)
data class PromiseRequirement(
    @PrimaryKey val id: String,
    val inspectionId: String,
    val roomId: String? = null,
    val roomName: String,
    val itemName: String,
    val expectedQuantity: Int? = null,
    val expectedBrand: String? = null,
    val expectedMaterial: String? = null,
    val expectedDimension: String? = null,
    val expectedFinish: String? = null,
    val installRequirement: String? = null,
    val sourceDocument: String = "",
    /** Exact excerpt from the OCR/PDF text so specifications are never invented. */
    val rawExcerpt: String = "",
    val observedQuantity: Int? = null,
    val observedBrand: String? = null,
    val observedCondition: String = "",
    val detectedObjects: String? = null,
    val ocrLabelText: String? = null,
    /** MATCHED, MISSING, POSSIBLE_MISMATCH, or REQUIRES_MANUAL_VERIFICATION. */
    val status: String = "REQUIRES_MANUAL_VERIFICATION",
    val docMediaPath: String? = null,
    val docMediaSha256: String? = null,
    val verifyMediaPath: String? = null,
    val verifyMediaSha256: String? = null,
    val findingId: String? = null,
    val updatedAt: Long = 0L,
)

/** One guided property commissioning test in FixtureCheck (Phase 5). */
@Entity(
    tableName = "fixture_checks",
    foreignKeys = [
        ForeignKey(Inspection::class, ["id"], ["inspectionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(FlatRoom::class, ["id"], ["roomId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("inspectionId"), Index("roomId")],
)
data class FixtureCommissionCheck(
    @PrimaryKey val id: String,
    val inspectionId: String,
    val roomId: String,
    /** ELECTRICAL, DOOR_WINDOW, PLUMBING, or APPLIANCE. */
    val category: String,
    val fixtureName: String,
    val totalPoints: Int? = null,
    val workingPoints: Int? = null,
    /** UNTESTED, WORKING, NOT_WORKING, INTERMITTENT, or DAMAGED. */
    val status: String = "UNTESTED",
    val brand: String? = null,
    val modelNumber: String? = null,
    val serialNumber: String? = null,
    val promisedSpec: String? = null,
    val userConfirmed: Boolean = false,
    val notes: String = "",
    val photoPath: String? = null,
    val photoSha256: String? = null,
    val audioPath: String? = null,
    val audioSha256: String? = null,
    val findingId: String? = null,
    val updatedAt: Long = 0L,
)
