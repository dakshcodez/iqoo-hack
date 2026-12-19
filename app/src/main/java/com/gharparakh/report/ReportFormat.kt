package com.gharparakh.report

import com.gharparakh.room3d.RoomGeometry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The files inside a `.gpr` bundle (ARCHITECTURE.md 5.2). The signature covers the exact bytes of
 * report.json; media files are covered through the SHA-256 listed for each one inside it.
 */
object BundleLayout {
    const val EXTENSION = "gpr"
    const val REPORT = "report.json"
    const val SIGNATURE = "signature.json"
    const val MEDIA_DIR = "media/"
    const val MIME_TYPE = "application/zip"
}

const val REPORT_SCHEMA = "gharparakh.report/1"
const val SIGNATURE_ALG = "ES256"

/**
 * Encoder for report.json and signature.json. Pretty-printed so the raw report is readable in the
 * Verifier. Output only needs to be stable within one signing: the verifier hashes the bytes it
 * received and never re-encodes them.
 */
val ReportJsonFormat = Json {
    prettyPrint = true
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

@Serializable
data class ReportJson(
    val schema: String = REPORT_SCHEMA,
    val inspectionId: String,
    val flatLabel: String,
    val startedAt: String,
    val endedAt: String,
    val app: ReportApp,
    val device: ReportDevice,
    val language: String,
    val rooms: List<ReportRoom>,
    val findings: List<ReportFinding>,
    val summary: ReportSummary? = null,
    val models: List<ReportModel> = emptyList(),
    val disclaimer: String,
)

@Serializable
data class ReportApp(val id: String, val version: String, val build: Int)

@Serializable
data class ReportDevice(val manufacturer: String, val model: String, val android: String, val sdk: Int)

/**
 * [tag] says how the room was chosen: "nfc", "qr" or "manual". [roomGeometry] is the room's
 * measured shape (Final-round 3D capture), present only when one was captured. It is left out of
 * the JSON when null, so reports without it are byte-for-byte what earlier versions wrote, and
 * readers that ignore unknown keys (this app's do) read reports that have it.
 */
@Serializable
data class ReportRoom(
    val code: String,
    val name: String,
    val tag: String,
    val roomGeometry: ReportRoomGeometry? = null,
)

/**
 * A room's shape as signed into report.json. Lengths are metres and the area square metres, all
 * rounded to 1 cm (0.01), because neither AR tracking nor a tape measure is better than that and
 * raw doubles would read as more exact than they are. [estimate] is always true: the sizes are
 * estimates and the PDF and the Verifier say so. [source] is "ar" (tapped in AR) or "manual"
 * (typed in). Corners run counter-clockwise seen from above; wall i runs from corner i to the next.
 */
@Serializable
data class ReportRoomGeometry(
    val version: Int,
    val source: String,
    val estimate: Boolean = true,
    val unit: String = "m",
    val corners: List<ReportCorner>,
    val ceilingHeight: Double,
    val floorArea: Double,
    val pins: List<ReportWallPin> = emptyList(),
) {
    companion object {
        /** Rounds to whole centimetres; dividing by 100.0 gives the double that prints as e.g. 3.1. */
        fun round(v: Double): Double = Math.round(v * 100) / 100.0

        /** The signed form of [g], keeping only pins whose finding is in [findingIds]. */
        fun of(g: RoomGeometry, findingIds: Set<String>): ReportRoomGeometry = ReportRoomGeometry(
            version = g.version,
            source = g.source.name.lowercase(),
            corners = g.corners.map { ReportCorner(round(it.x), round(it.y)) },
            ceilingHeight = round(g.ceilingHeight),
            floorArea = round(g.area),
            pins = g.pins.filter { it.findingId in findingIds }
                .map { ReportWallPin(it.findingId, it.wall, round(it.along), round(it.height)) },
        )
    }
}

@Serializable
data class ReportCorner(val x: Double, val y: Double)

/** [along] is metres from the start of wall [wall]; [height] metres above the floor. */
@Serializable
data class ReportWallPin(val findingId: String, val wall: Int, val along: Double, val height: Double)

@Serializable
data class ReportFinding(
    val id: String,
    /** Room code, matching [ReportRoom.code]. */
    val room: String,
    val type: String,
    /** The type the app first recorded, present only if the user changed it. */
    val originalType: String? = null,
    val source: String,
    val confidence: Float? = null,
    val severity: String? = null,
    val surface: String? = null,
    val plan: PlanPoint? = null,
    val note: String = "",
    val createdAt: String,
    val model: String? = null,
    val media: List<ReportMedia> = emptyList(),
    val measurements: List<ReportMeasurement> = emptyList(),
)

@Serializable
data class PlanPoint(val x: Float, val y: Float)

/** [file] is the path inside the bundle, `media/<sha256>.<ext>`. */
@Serializable
data class ReportMedia(val kind: String, val file: String, val sha256: String)

@Serializable
data class ReportMeasurement(
    val kind: String,
    val value: Double,
    val unit: String,
    val low: Double,
    val high: Double,
    val method: String,
)

/** [draftedBy] is "template" or "llm". */
@Serializable
data class ReportSummary(val text: String, val language: String, val draftedBy: String, val confirmedByUser: Boolean)

@Serializable
data class ReportModel(val name: String, val version: String, val sha256: String? = null)

/** signature.json. Binary values are standard Base64; hashes are lowercase hex. */
@Serializable
data class SignatureJson(
    val alg: String = SIGNATURE_ALG,
    val payload: String = BundleLayout.REPORT,
    val payloadSha256: String,
    /** DER-encoded ECDSA signature over the report.json bytes. */
    val signature: String,
    /** X.509 SubjectPublicKeyInfo of the per-report key. */
    val publicKey: String,
    /** DER certificates, leaf first. Empty when the phone could not attest the key. */
    val attestationChain: List<String> = emptyList(),
    /** What the signing phone reported: STRONGBOX, TRUSTED_ENVIRONMENT, SOFTWARE or UNKNOWN. */
    val keySecurityLevel: String,
    val signedAt: String,
)
