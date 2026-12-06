package com.safecircle.app.ml

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import kotlin.math.sqrt

/** Android glue: streams accelerometer readings (SENSOR_DELAY_GAME: ~125 Hz on the Galaxy A26) into [MotionAnalyzer]. */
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
        // Debug: adb shell setprop log.tag.MotionDetector VERBOSE, then adb logcat MotionDetector:V *:S
        // Only unusual readings are logged (g < 0.7 or > 1.8), so the log buffer keeps minutes of history.
        if (Log.isLoggable(TAG, Log.VERBOSE)) {
            val (x, y, z) = event.values
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (g < 0.7f || g > 1.8f) Log.v(TAG, "t=$tMs g=${"%.2f".format(g)}")
        }
        analyzer.onSample(tMs, event.values[0], event.values[1], event.values[2])?.let(onEvent)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object { const val TAG = "MotionDetector" }
}
