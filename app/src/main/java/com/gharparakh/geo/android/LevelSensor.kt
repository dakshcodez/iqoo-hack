package com.gharparakh.geo.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.gharparakh.geo.Level
import com.gharparakh.geo.LowPass3
import com.gharparakh.geo.RateMeter
import com.gharparakh.geo.SteadyGravity

/**
 * Filtered gravity in the sensor frame plus what the phone gave us. [steady] is the mean over
 * the last second when the phone was held still (null while it moves); recorded values use it.
 */
data class GravityReading(
    val x: Double, val y: Double, val z: Double, val sensor: String, val rateHz: Double,
    val steady: DoubleArray? = null,
)

/**
 * Gravity for the bubble level (ARCHITECTURE.md 5.6): from TYPE_ROTATION_VECTOR (fused
 * accelerometer, gyro and magnetometer) when present, else TYPE_GRAVITY, else the raw
 * accelerometer, low-pass filtered in every case. Requested at SENSOR_DELAY_GAME; the measured
 * rate is reported, never assumed. Which source is steadier on the iQOO is UNVERIFIED.
 */
class LevelSensor(context: Context, private val onReading: (GravityReading) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val filter = LowPass3(if (sensor?.type == Sensor.TYPE_ACCELEROMETER) 0.25 else 0.12)
    private val sourceName = when (sensor?.type) {
        Sensor.TYPE_ROTATION_VECTOR -> "rotation vector"
        Sensor.TYPE_GRAVITY -> "gravity"
        else -> "accelerometer"
    }
    private val rate = RateMeter()
    private val steady = SteadyGravity()

    val available: Boolean get() = sensor != null

    fun start() {
        filter.reset()
        rate.reset()
        steady.reset()
        sensor?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm?.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val g = if (e.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            Level.gravityFromRotationVector(
                e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(),
                e.values.getOrNull(3)?.toDouble(),
            )
        } else {
            doubleArrayOf(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
        }
        val v = filter.update(g[0], g[1], g[2], e.timestamp)
        steady.add(g[0], g[1], g[2], e.timestamp)
        rate.onEvent(e.timestamp)
        onReading(GravityReading(v[0], v[1], v[2], sourceName, rate.rateHz, steady.steady()))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
