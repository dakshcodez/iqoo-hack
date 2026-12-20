package com.gharparakh.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tan

/** Phone orientation relative to gravity, in degrees. */
data class Tilt(
    /** Rotation about the phone's x axis (top edge up or down). */
    val pitchDeg: Double,
    /** Rotation about the phone's y axis (left or right edge down). */
    val rollDeg: Double,
)

/**
 * Bubble level maths (ARCHITECTURE.md 5.6). Input is a gravity vector in the Android sensor
 * frame (x right, y up the screen, z out of the screen), from TYPE_GRAVITY or derived from
 * TYPE_ROTATION_VECTOR.
 */
object Level {
    /**
     * Gravity in the phone's frame (as an accelerometer reports it, +g along "up") from an
     * Android rotation vector (x, y, z and optionally w of the unit quaternion). This is the
     * bottom row of the device-to-world rotation matrix times g, the same as
     * SensorManager.getRotationMatrixFromVector followed by taking R[6], R[7], R[8].
     */
    fun gravityFromRotationVector(x: Double, y: Double, z: Double, w: Double? = null, g: Double = 9.80665): DoubleArray {
        val qw = w ?: sqrt(maxOf(0.0, 1.0 - x * x - y * y - z * z))
        return doubleArrayOf(
            2 * (x * z - qw * y) * g,
            2 * (y * z + qw * x) * g,
            (1 - 2 * (x * x + y * y)) * g,
        )
    }

    /** Phone lying flat on a floor or worktop: both angles are 0 when level. */
    fun flat(gx: Double, gy: Double, gz: Double): Tilt = Tilt(
        pitchDeg = Math.toDegrees(atan2(gy, sqrt(gx * gx + gz * gz))),
        rollDeg = Math.toDegrees(atan2(-gx, sqrt(gy * gy + gz * gz))),
    )

    /**
     * Slope of a floor or worktop under a phone lying flat on it, in degrees: the angle between
     * gravity and the screen normal. Pitch and roll each give the slope along one edge of the
     * phone only; tilted about both at once (3° and 3°) the surface slopes about 4.24°, and the
     * larger of the two would understate it. Face down works the same as face up.
     */
    fun floorSlopeDeg(gx: Double, gy: Double, gz: Double): Double =
        Math.toDegrees(atan2(sqrt(gx * gx + gy * gy), abs(gz)))

    /**
     * Phone held upright with its back flat on a wall (portrait or landscape): pitch is how far
     * the wall leans out of plumb (positive = top leans toward the user), roll is how far the
     * phone's edges are from horizontal/vertical, whichever is nearer.
     */
    fun onWall(gx: Double, gy: Double, gz: Double): Tilt {
        val inPlane = Math.toDegrees(atan2(gx, gy)) // angle of gravity within the screen plane
        val nearest = Math.round(inPlane / 90.0) * 90.0
        return Tilt(
            pitchDeg = Math.toDegrees(atan2(gz, sqrt(gx * gx + gy * gy))),
            rollDeg = inPlane - nearest,
        )
    }

    /** Angle from level as a slope in mm per metre. */
    fun mmPerMetre(deg: Double): Double = tan(Math.toRadians(deg)) * 1000.0
}

/**
 * First-order low-pass filter for sensor vectors, parameterised by time constant so it behaves
 * the same at any sensor rate. The level bubble uses about 0.15 s.
 */
class LowPass3(private val timeConstantS: Double = 0.15) {
    private var initialised = false
    private var lastNs = 0L
    val value = DoubleArray(3)

    fun update(x: Double, y: Double, z: Double, timestampNs: Long): DoubleArray {
        if (!initialised) {
            value[0] = x; value[1] = y; value[2] = z
            initialised = true
        } else {
            val dt = ((timestampNs - lastNs).coerceAtLeast(0L)) / 1e9
            val a = 1.0 - exp(-dt / timeConstantS)
            value[0] += a * (x - value[0]); value[1] += a * (y - value[1]); value[2] += a * (z - value[2])
        }
        lastNs = timestampNs
        return value
    }

    fun reset() { initialised = false }
}

/**
 * Mean gravity over the last [windowS] seconds, and whether the phone was held still for it.
 * Readings that are recorded (a wall point, a saved slope) use this mean instead of the
 * low-passed value: on simulated noise the low-pass alone wandered past 0.1° on a stationary
 * phone, and the mean of a still second did not (GeoTest.stationaryPhoneReadsWithinATenthOfADegree,
 * docs/validation.md). The window and the stillness limit are UNVERIFIED on the phones.
 */
class SteadyGravity(private val windowS: Double = 1.0, private val stillStd: Double = STILL_STD) {
    private val xs = ArrayDeque<DoubleArray>() // x, y, z, time in s

    fun add(x: Double, y: Double, z: Double, timestampNs: Long) {
        val t = timestampNs / 1e9
        if (xs.isNotEmpty() && t < xs.last()[3]) xs.clear() // sensor restarted
        xs.addLast(doubleArrayOf(x, y, z, t))
        while (xs.size > 1 && t - xs.first()[3] > windowS) xs.removeFirst()
    }

    fun reset() = xs.clear()

    /** The window's mean if it is full and every axis varied by less than [stillStd]; else null. */
    fun steady(): DoubleArray? {
        if (xs.size < MIN_SAMPLES || xs.last()[3] - xs.first()[3] < 0.8 * windowS) return null
        val m = DoubleArray(3)
        for (v in xs) for (i in 0..2) m[i] += v[i]
        for (i in 0..2) m[i] /= xs.size
        for (i in 0..2) {
            var ss = 0.0
            for (v in xs) ss += (v[i] - m[i]) * (v[i] - m[i])
            if (sqrt(ss / (xs.size - 1)) > stillStd) return null
        }
        return m
    }

    companion object {
        /** Per-axis standard deviation (m/s^2) above which the phone counts as moving. UNVERIFIED. */
        const val STILL_STD = 0.08
        const val MIN_SAMPLES = 10
    }
}

/**
 * Measured event rate over windows of about one second, from sensor timestamps in ns. Call
 * [reset] whenever the sensor is restarted, so the time it was stopped is not counted.
 */
class RateMeter(private val windowNs: Long = 1_000_000_000L) {
    private var count = 0
    private var windowStart = -1L

    /** Events per second over the last complete window; 0 until one window has passed. */
    var rateHz = 0.0
        private set

    fun onEvent(timestampNs: Long) {
        if (windowStart < 0) { windowStart = timestampNs; count = 0; return }
        count++
        val span = timestampNs - windowStart
        if (span >= windowNs) {
            rateHz = count * 1e9 / span
            count = 0
            windowStart = timestampNs
        }
    }

    fun reset() {
        count = 0
        windowStart = -1L
        rateHz = 0.0
    }
}

/**
 * Screening flatness check: the user holds the phone edge on the wall at several points and the
 * app records the wall's lean at each. A flat, plumb wall gives the same angle everywhere.
 * This is a screening check, not a straightedge survey; the UI says so.
 */
class FlatnessCheck {
    private val readings = mutableListOf<Double>()
    val points: List<Double> get() = readings

    fun add(leanDeg: Double) { readings += leanDeg }
    fun clear() = readings.clear()

    data class Result(
        val count: Int,
        val meanLeanDeg: Double,
        /** Max minus min lean across the points. */
        val spreadDeg: Double,
        val spreadMmPerMetre: Double,
        val maxAbsLeanMmPerMetre: Double,
    )

    fun result(): Result? {
        if (readings.size < 2) return null
        val spread = readings.max() - readings.min()
        return Result(
            count = readings.size,
            meanLeanDeg = readings.average(),
            spreadDeg = spread,
            spreadMmPerMetre = Level.mmPerMetre(spread),
            maxAbsLeanMmPerMetre = Level.mmPerMetre(readings.maxOf { abs(it) }),
        )
    }
}

/** A phone's own level error: what it reads on a truly level surface, in degrees per axis. */
data class LevelBias(val pitchDeg: Double, val rollDeg: Double)

/**
 * The reversal (flip) test a spirit level is checked with. Read the phone flat on a spot, turn it
 * 180° about the vertical on the same spot, read again. The surface's real tilt changes sign
 * between the two readings and the sensor's bias does not, so half their sum is the bias and half
 * their difference is the real tilt. Needs no reference surface: any steady spot works.
 */
object ReversalCalibration {
    fun bias(first: Tilt, reversed: Tilt): LevelBias =
        LevelBias((first.pitchDeg + reversed.pitchDeg) / 2.0, (first.rollDeg + reversed.rollDeg) / 2.0)

    fun correct(t: Tilt, b: LevelBias): Tilt = Tilt(t.pitchDeg - b.pitchDeg, t.rollDeg - b.rollDeg)

    /**
     * Full slope from per-axis angles of a phone lying flat. [Level.flat] gives sin(pitch) = gy/g and
     * sin(roll) = -gx/g, so sin(slope)² = sin(pitch)² + sin(roll)², the same as [Level.floorSlopeDeg].
     */
    fun slopeDeg(t: Tilt): Double {
        val a = kotlin.math.sin(Math.toRadians(t.pitchDeg))
        val b = kotlin.math.sin(Math.toRadians(t.rollDeg))
        return Math.toDegrees(kotlin.math.asin(sqrt(a * a + b * b).coerceAtMost(1.0)))
    }

    /** A bias this large means the phone was moved between readings, not a sensor error. */
    const val MAX_PLAUSIBLE_BIAS_DEG = 3.0

    fun plausible(b: LevelBias): Boolean = abs(b.pitchDeg) <= MAX_PLAUSIBLE_BIAS_DEG && abs(b.rollDeg) <= MAX_PLAUSIBLE_BIAS_DEG
}

/**
 * Repeated readings of one spot: the mean, the sample standard deviation and the min to max range.
 * The spread is the repeatability the UI shows next to the mean; it is not accuracy against a
 * reference instrument (docs/validation.md has those comparisons once they are made).
 */
class RepeatedReadings(private val capacity: Int = 10) {
    private val values = ArrayDeque<Double>()
    val count: Int get() = values.size
    val all: List<Double> get() = values.toList()

    fun add(v: Double) {
        if (values.size == capacity) values.removeFirst()
        values.addLast(v)
    }

    fun clear() = values.clear()

    data class Stats(val count: Int, val mean: Double, val sd: Double, val min: Double, val max: Double)

    fun stats(): Stats? {
        if (values.isEmpty()) return null
        val mean = values.average()
        val sd = if (values.size < 2) 0.0 else sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
        return Stats(values.size, mean, sd, values.min(), values.max())
    }
}
