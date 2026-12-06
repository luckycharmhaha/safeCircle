package com.safecircle.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Feeds synthetic accelerometer traces (50 Hz) into the analyzer.
 * Run with:  ./gradlew test   (or the green arrow next to the class in Android Studio)
 */
class MotionAnalyzerTest {

    private val G = 9.80665f
    private val stepMs = 20L // 50 Hz

    /** Feeds magnitude-in-g values (put on the z axis) and returns every event emitted. */
    private fun run(analyzer: MotionAnalyzer, trace: List<Double>): List<MotionEvent> {
        val events = mutableListOf<MotionEvent>()
        trace.forEachIndexed { i, g ->
            analyzer.onSample(i * stepMs, 0f, 0f, (g * G).toFloat())?.let { events += it }
        }
        return events
    }

    private fun repeat(g: Double, ms: Long) = List((ms / stepMs).toInt()) { g }

    @Test
    fun `hard fall then lying still is a FALL`() {
        val trace = repeat(1.0, 1_000) +   // standing
            repeat(0.2, 300) +              // free fall
            repeat(3.5, 60) +               // impact
            repeat(1.0, 2_500)              // lying still
        assertEquals(listOf(MotionEvent.FALL), run(MotionAnalyzer(), trace))
    }

    @Test
    fun `drop followed by being picked up and moving is not a fall`() {
        val moving = List(125) { i -> 1.0 + 0.6 * sin(2 * PI * 2.0 * i * stepMs / 1000.0) }
        val trace = repeat(1.0, 1_000) + repeat(0.2, 300) + repeat(3.0, 60) + moving
        assertTrue(run(MotionAnalyzer(), trace).isEmpty())
    }

    @Test
    fun `putting the phone down on a table is not a fall`() {
        // Seen on the phone: a short dip as the hand moves down, a hit on the table, then still.
        val trace = repeat(1.0, 1_000) +   // in the hand
            repeat(0.3, 40) +               // quick downward movement (2 readings)
            repeat(3.0, 40) +               // hits the table
            repeat(1.0, 3_000)              // lying still
        assertTrue(run(MotionAnalyzer(), trace).isEmpty())
    }

    @Test
    fun `normal walking triggers nothing`() {
        val walking = List(500) { i -> 1.0 + 0.3 * sin(2 * PI * 1.8 * i * stepMs / 1000.0) }
        assertTrue(run(MotionAnalyzer(), walking).isEmpty())
    }

    @Test
    fun `violent shaking is a STRUGGLE`() {
        // 4 Hz alternation between 0.5g and 3.2g for 3 seconds.
        val shaking = List(150) { i -> if ((i / 6) % 2 == 0) 3.2 else 0.5 }
        assertEquals(listOf(MotionEvent.STRUGGLE), run(MotionAnalyzer(), shaking))
    }

    @Test
    fun `cooldown suppresses repeated events`() {
        val shaking = List(400) { i -> if ((i / 6) % 2 == 0) 3.2 else 0.5 } // 8 s of shaking
        assertEquals(1, run(MotionAnalyzer(), shaking).size)
    }
}
