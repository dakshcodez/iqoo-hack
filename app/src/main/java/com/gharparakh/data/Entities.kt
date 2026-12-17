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
enum class FindingSource { VISION, TAP, VOICE, MANUAL, MEASURE }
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

/** A recorded tap from the hidden data collection screen, used to train TapSound. */
@Entity(tableName = "tap_samples")
data class TapSample(
    @PrimaryKey val id: String,
    val label: TapLabel? = null,
    val spotId: String,
    val surface: String,
    val tool: String,
    val wavPath: String,
    val featuresJson: String? = null,
    val createdAt: Long,
)
