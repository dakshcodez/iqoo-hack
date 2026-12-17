package com.gharparakh.geo.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.gharparakh.geo.Level
import com.gharparakh.geo.LowPass3

/** Filtered gravity in the sensor frame plus what the phone gave us. */
data class GravityReading(val x: Double, val y: Double, val z: Double, val sensor: String, val rateHz: Double)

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
    private var count = 0
    private var windowStart = 0L
    private var rate = 0.0

    val available: Boolean get() = sensor != null

    fun start() {
        filter.reset()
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
        if (windowStart == 0L) windowStart = e.timestamp
        count++
        val span = e.timestamp - windowStart
        if (span >= 1_000_000_000L) {
            rate = count * 1e9 / span
            count = 0
            windowStart = e.timestamp
        }
        onReading(GravityReading(v[0], v[1], v[2], sourceName, rate))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
