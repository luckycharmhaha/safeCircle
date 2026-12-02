package com.safecircle.app.ml

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Android glue: streams accelerometer readings (~50 Hz) into [MotionAnalyzer]. */
class MotionDetector(
    context: Context,
    private val onEvent: (MotionEvent) -> Unit,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val analyzer = MotionAnalyzer()

    /** Returns false if the device has no accelerometer. */
    fun start(): Boolean {
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        return sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() = sensorManager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        val tMs = event.timestamp / 1_000_000 // sensor timestamps are in nanoseconds
        analyzer.onSample(tMs, event.values[0], event.values[1], event.values[2])?.let(onEvent)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
