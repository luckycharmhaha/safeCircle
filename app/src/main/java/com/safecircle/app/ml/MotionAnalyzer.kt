package com.safecircle.app.ml

import kotlin.math.sqrt

enum class MotionEvent { FALL, STRUGGLE }

/**
 * Pure-Kotlin signal analysis of accelerometer data (no Android imports, so it is unit-tested
 * on the JVM — see MotionAnalyzerTest).
 *
 * Everything is in units of g (1g = 9.81 m/s^2 = phone at rest).
 *
 * FALL is a 3-stage pattern from fall-detection research:
 *   1. free fall   - magnitude stays well below 1g for at least [Config.minFreeFallMs]
 *                    (a real fall lasts 0.3 s+; a quick hand movement when you put the
 *                    phone down dips for only a reading or two, so it must not count)
 *   2. impact      - a spike above ~2.5g within 1 s of the free fall
 *   3. stillness   - 2 s later the signal is almost flat (person/phone lying still)
 *
 * STRUGGLE is a burst of many strong spikes in a short window (phone being shaken or snatched).
 *
 * These are hand-tuned thresholds (a "rule-based classifier"). Phase 2 of the roadmap replaces
 * them with a small model trained on a public fall dataset, using the same features.
 */
class MotionAnalyzer(private val config: Config = Config()) {

    data class Config(
        val freeFallG: Double = 0.4,
        val minFreeFallMs: Long = 100,
        val impactG: Double = 2.5,
        val impactWindowMs: Long = 1_000,
        val stillnessDelayMs: Long = 2_000,
        val stillnessWindowMs: Long = 1_500,
        val stillnessMaxStdG: Double = 0.1,
        val struggleWindowMs: Long = 3_000,
        val strugglePeakG: Double = 2.7,
        val strugglePeaks: Int = 8,
        val cooldownMs: Long = 30_000,
        val bufferMs: Long = 4_000,
    )

    private data class Sample(val t: Long, val g: Double)

    private val buffer = ArrayDeque<Sample>()
    private var lowSince = NONE   // start of the current run of readings below freeFallG
    private var freeFallAt = NONE
    private var impactAt = NONE
    private var lastEventAt = Long.MIN_VALUE / 2

    /** Feed one accelerometer reading (m/s^2). Returns an event when one is recognised. */
    fun onSample(timeMs: Long, x: Float, y: Float, z: Float): MotionEvent? {
        val g = sqrt((x * x + y * y + z * z).toDouble()) / GRAVITY
        buffer.addLast(Sample(timeMs, g))
        while (buffer.first().t < timeMs - config.bufferMs) buffer.removeFirst()

        if (timeMs - lastEventAt < config.cooldownMs) return null

        // ---- Fall state machine ----
        if (impactAt == NONE) {
            if (g < config.freeFallG) {
                if (lowSince == NONE) lowSince = timeMs
                if (timeMs - lowSince >= config.minFreeFallMs) freeFallAt = timeMs
            } else {
                lowSince = NONE
            }
            if (freeFallAt != NONE && timeMs - freeFallAt > config.impactWindowMs) freeFallAt = NONE
            if (freeFallAt != NONE && g > config.impactG) impactAt = timeMs
        } else if (timeMs - impactAt >= config.stillnessDelayMs) {
            val window = buffer.filter { it.t >= timeMs - config.stillnessWindowMs }.map { it.g }
            impactAt = NONE
            freeFallAt = NONE
            lowSince = NONE
            if (std(window) < config.stillnessMaxStdG) return emit(timeMs, MotionEvent.FALL)
        }

        // ---- Struggle: count rising edges above the peak threshold ----
        var peaks = 0
        var above = false
        for (s in buffer) {
            if (s.t < timeMs - config.struggleWindowMs) continue
            val isAbove = s.g > config.strugglePeakG
            if (isAbove && !above) peaks++
            above = isAbove
        }
        if (peaks >= config.strugglePeaks) return emit(timeMs, MotionEvent.STRUGGLE)

        return null
    }

    private fun emit(t: Long, e: MotionEvent): MotionEvent {
        lastEventAt = t
        lowSince = NONE
        freeFallAt = NONE
        impactAt = NONE
        return e
    }

    private fun std(values: List<Double>): Double {
        if (values.size < 2) return Double.MAX_VALUE
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    private companion object {
        const val GRAVITY = 9.80665
        const val NONE = -1L
    }
}
