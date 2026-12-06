package com.safecircle.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small on-device settings store (which AI detectors are switched on). */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("safecircle_settings", Context.MODE_PRIVATE)

    private val _screamDetection = MutableStateFlow(prefs.getBoolean(KEY_SCREAM, true))
    val screamDetection: StateFlow<Boolean> = _screamDetection.asStateFlow()

    private val _motionDetection = MutableStateFlow(prefs.getBoolean(KEY_MOTION, true))
    val motionDetection: StateFlow<Boolean> = _motionDetection.asStateFlow()

    /**
     * Test mode: automatic alerts still run the detectors and the countdown, but at the end
     * nothing is sent (no SMS, no circle alert). Manual SOS is always real.
     * On by default while the detectors are being tuned.
     */
    private val _testMode = MutableStateFlow(prefs.getBoolean(KEY_TEST_MODE, true))
    val testMode: StateFlow<Boolean> = _testMode.asStateFlow()

    fun setTestMode(on: Boolean) {
        prefs.edit().putBoolean(KEY_TEST_MODE, on).apply(); _testMode.value = on
    }

    fun setScreamDetection(on: Boolean) {
        prefs.edit().putBoolean(KEY_SCREAM, on).apply(); _screamDetection.value = on
    }

    fun setMotionDetection(on: Boolean) {
        prefs.edit().putBoolean(KEY_MOTION, on).apply(); _motionDetection.value = on
    }

    private companion object {
        const val KEY_SCREAM = "scream_detection"
        const val KEY_MOTION = "motion_detection"
        const val KEY_TEST_MODE = "test_mode"
    }
}
