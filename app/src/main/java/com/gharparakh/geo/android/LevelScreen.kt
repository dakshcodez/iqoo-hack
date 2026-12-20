package com.gharparakh.geo.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.gharparakh.livescan.WhileResumed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gharparakh.R
import com.gharparakh.geo.FlatnessCheck
import com.gharparakh.geo.Level
import com.gharparakh.geo.LevelBias
import com.gharparakh.geo.RepeatedReadings
import com.gharparakh.geo.ReversalCalibration
import com.gharparakh.geo.Tilt
import kotlin.math.abs
import kotlin.math.min

/** Result handed to the app when the user saves a level or flatness reading as a finding. */
data class LevelMeasurement(
    val kind: String, // "tilt" or "flatness"
    val valueDeg: Double,
    val mmPerMetre: Double,
    val points: List<Double>,
    val sensor: String,
)

/**
 * Bubble level and screening flatness check (ARCHITECTURE.md 5.6). Floor mode: phone flat on
 * the floor. Wall mode: phone back flat on the wall; "Add point" records the wall's lean at
 * each place the user holds it.
 */
@Composable
fun LevelScreen(onSave: (LevelMeasurement) -> Unit = {}, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var reading by remember { mutableStateOf<GravityReading?>(null) }
    var wallMode by remember { mutableStateOf(true) }
    val flatness = remember { FlatnessCheck() }
    var points by remember { mutableIntStateOf(0) }
    // Point count when the flatness result was last saved, so a second tap does not save it twice.
    var savedAtPoints by remember { mutableIntStateOf(-1) }
    // Time of the last tilt save: a double tap within a second and a half saves once.
    var lastTiltSaveMs by remember { mutableLongStateOf(0L) }
    val sensor = remember { LevelSensor(context) { reading = it } }
    // The phone's own bias from the flip test, kept across visits: it belongs to the phone, not the room.
    val prefs = remember { context.getSharedPreferences(LEVEL_PREFS, android.content.Context.MODE_PRIVATE) }
    var bias by remember {
        mutableStateOf(
            if (prefs.contains(KEY_BIAS_PITCH)) LevelBias(prefs.getFloat(KEY_BIAS_PITCH, 0f).toDouble(), prefs.getFloat(KEY_BIAS_ROLL, 0f).toDouble()) else null,
        )
    }
    var flipFirst by remember { mutableStateOf<Tilt?>(null) }
    var flipRejected by remember { mutableStateOf(false) }
    val repeats = remember { RepeatedReadings() }
    var repeatCount by remember { mutableIntStateOf(0) }

    // Sensors run only while this screen is in the foreground.
    WhileResumed(Unit, start = sensor::start, stop = sensor::stop)

    val g = reading
    // The bubble follows the low-passed value; the numbers, points and saves use the mean of the
    // last still second when there is one, which is steadier (docs/validation.md).
    val still = g?.steady
    val v = still ?: g?.let { doubleArrayOf(it.x, it.y, it.z) }
    val bubbleTilt: Tilt? = g?.let { if (wallMode) Level.onWall(it.x, it.y, it.z) else Level.flat(it.x, it.y, it.z) }
    val tilt: Tilt? = v?.let { if (wallMode) Level.onWall(it[0], it[1], it[2]) else Level.flat(it[0], it[1], it[2]) }
    // Wall: how far the wall leans out of plumb. Floor: the full slope, combining both axes.
    val rawFlat: Tilt? = v?.let { Level.flat(it[0], it[1], it[2]) }
    val main: Double? = v?.let {
        when {
            wallMode -> Level.onWall(it[0], it[1], it[2]).pitchDeg
            bias != null -> ReversalCalibration.slopeDeg(ReversalCalibration.correct(rawFlat!!, bias!!))
            else -> Level.floorSlopeDeg(it[0], it[1], it[2])
        }
    }
    val onSurface = main != null && abs(main) <= MAX_ON_SURFACE_DEG
    val canRecord = onSurface && still != null

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.geo_level_title), style = MaterialTheme.typography.headlineMedium)
        if (!sensor.available) {
            Text(stringResource(R.string.geo_no_sensor), color = MaterialTheme.colorScheme.error)
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = wallMode, onClick = { wallMode = true }, label = { Text(stringResource(R.string.geo_mode_wall)) })
            FilterChip(selected = !wallMode, onClick = { wallMode = false }, label = { Text(stringResource(R.string.geo_mode_floor)) })
        }
        Text(stringResource(if (wallMode) R.string.geo_wall_hint else R.string.geo_floor_hint), style = MaterialTheme.typography.bodyMedium)

        Bubble(bubbleTilt, Modifier.fillMaxWidth(0.8f).aspectRatio(1f))

        if (tilt != null && main != null) {
            val t = tilt
            // Past ~10° the phone is not resting on the surface, and a slope in mm per metre is meaningless.
            if (onSurface) {
                Text(stringResource(R.string.geo_tilt_value, main, Level.mmPerMetre(abs(main))), fontSize = 28.sp)
            } else {
                Text(stringResource(R.string.geo_not_on_surface, abs(main)), fontSize = 22.sp, color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.geo_tilt_axes, t.pitchDeg, t.rollDeg), style = MaterialTheme.typography.bodySmall)
            if (onSurface && still == null) Text(stringResource(R.string.geo_hold_still), style = MaterialTheme.typography.bodySmall)
        }

        if (wallMode) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { tilt?.let { flatness.add(it.pitchDeg); points = flatness.points.size } },
                    enabled = canRecord, modifier = Modifier.weight(1f).heightIn(min = 64.dp)) { Text(stringResource(R.string.geo_add_point), fontSize = 18.sp) }
                OutlinedButton(onClick = { flatness.clear(); points = 0; savedAtPoints = -1 }, Modifier.weight(1f).heightIn(min = 64.dp)) {
                    Text(stringResource(R.string.geo_clear_points))
                }
            }
            val r = if (points >= 2) flatness.result() else null
            Text(pluralStringResource(R.plurals.geo_points, points, points))
            r?.let {
                Text(stringResource(R.string.geo_flatness_result, it.spreadDeg, it.spreadMmPerMetre, it.maxAbsLeanMmPerMetre))
                Button(onClick = {
                    savedAtPoints = points
                    onSave(LevelMeasurement("flatness", it.spreadDeg, it.spreadMmPerMetre, flatness.points.toList(), g?.sensor ?: ""))
                }, enabled = savedAtPoints != points, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.geo_save)) }
            }
        } else if (tilt != null && main != null) {
            val t = tilt
            // Repeated readings of the same spot: lift the phone, put it back, add a reading.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { repeats.add(main); repeatCount = repeats.count },
                    enabled = canRecord,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) { Text(stringResource(R.string.geo_repeat_add)) }
                OutlinedButton(onClick = { repeats.clear(); repeatCount = 0 }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.geo_clear_points))
                }
            }
            val stats = if (repeatCount > 0) repeats.stats() else null
            stats?.let { st ->
                Text(stringResource(R.string.geo_repeat_stats, st.mean, st.sd, st.count, st.min, st.max), style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastTiltSaveMs < 1500) return@Button
                lastTiltSaveMs = now
                val value = if (stats != null && stats.count >= 2) stats.mean else main
                val sensorName = (g?.sensor ?: "") + (if (bias != null) "+flip-calibrated" else "") + (if (stats != null && stats.count >= 2) "+mean-of-${stats.count}" else "")
                val points = if (stats != null && stats.count >= 2) repeats.all else listOf(t.pitchDeg, t.rollDeg)
                onSave(LevelMeasurement("tilt", value, Level.mmPerMetre(abs(value)), points, sensorName))
            },
                enabled = canRecord || (stats?.count ?: 0) >= 2, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.geo_save)) }

            // Flip test: calibrates this phone's own level error.
            Text(stringResource(R.string.geo_calib_heading), style = MaterialTheme.typography.titleMedium)
            val b = bias
            Text(
                when {
                    b != null -> stringResource(R.string.geo_calib_done, b.pitchDeg, b.rollDeg)
                    flipFirst != null -> stringResource(R.string.geo_calib_step2)
                    else -> stringResource(R.string.geo_calib_step1)
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (flipRejected) Text(stringResource(R.string.geo_calib_rejected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val raw = rawFlat ?: return@OutlinedButton
                        val first = flipFirst
                        if (first == null) {
                            flipFirst = raw
                            flipRejected = false
                        } else {
                            val found = ReversalCalibration.bias(first, raw)
                            flipFirst = null
                            if (ReversalCalibration.plausible(found)) {
                                bias = found
                                prefs.edit().putFloat(KEY_BIAS_PITCH, found.pitchDeg.toFloat()).putFloat(KEY_BIAS_ROLL, found.rollDeg.toFloat()).apply()
                            } else {
                                flipRejected = true
                            }
                        }
                    },
                    enabled = canRecord,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) { Text(stringResource(if (flipFirst == null) R.string.geo_calib_record1 else R.string.geo_calib_record2)) }
                if (b != null || flipFirst != null) {
                    OutlinedButton(
                        onClick = {
                            bias = null
                            flipFirst = null
                            prefs.edit().remove(KEY_BIAS_PITCH).remove(KEY_BIAS_ROLL).apply()
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    ) { Text(stringResource(R.string.geo_calib_clear)) }
                }
            }
        }
        g?.let { Text(stringResource(R.string.geo_sensor_info, it.sensor, it.rateHz), style = MaterialTheme.typography.bodySmall) }
        Text(stringResource(R.string.geo_level_limits), style = MaterialTheme.typography.bodySmall)
    }
}

private const val LEVEL_PREFS = "geo_level"
private const val KEY_BIAS_PITCH = "bias_pitch_deg"
private const val KEY_BIAS_ROLL = "bias_roll_deg"

/** Beyond this the phone is not lying on the wall or floor being measured. */
private const val MAX_ON_SURFACE_DEG = 10.0


/** Bubble moves opposite to the tilt like a real level; the ring marks ±2°, the edge ±10°. */
@Composable
internal fun Bubble(tilt: Tilt?, modifier: Modifier) {
    val ok = Color(0xFF1B6B3A)
    val off = Color(0xFFB3261E)
    val ring = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val r = min(size.width, size.height) / 2
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(ring, r, c, style = Stroke(4f))
        drawCircle(ring, r * 0.2f, c, style = Stroke(2f))
        drawLine(ring, Offset(c.x - r, c.y), Offset(c.x + r, c.y))
        drawLine(ring, Offset(c.x, c.y - r), Offset(c.x, c.y + r))
        val t = tilt ?: return@Canvas
        val maxDeg = 10.0
        val bx = (-t.rollDeg / maxDeg).coerceIn(-1.0, 1.0).toFloat() * (r - r * 0.12f)
        val by = (t.pitchDeg / maxDeg).coerceIn(-1.0, 1.0).toFloat() * (r - r * 0.12f)
        val level = abs(t.pitchDeg) < 0.5 && abs(t.rollDeg) < 0.5
        drawCircle(if (level) ok else off, r * 0.12f, Offset(c.x + bx, c.y + by))
    }
}
