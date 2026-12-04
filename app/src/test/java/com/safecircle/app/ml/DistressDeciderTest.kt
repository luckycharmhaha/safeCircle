package com.safecircle.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DistressDeciderTest {

    private val quiet = emptyMap<String, Float>()

    @Test
    fun singleScreamFrameDoesNotFire() {
        val d = DistressDecider()
        assertNull(d.update(0.99f, quiet))
        repeat(5) { assertNull(d.update(0.1f, quiet)) }
    }

    @Test
    fun twoScreamFramesWithinWindowFire() {
        val d = DistressDecider()
        assertNull(d.update(0.95f, quiet))
        assertNull(d.update(0.2f, quiet))
        val hit = d.update(0.97f, quiet)
        assertNotNull(hit)
        assertEquals(DistressDecider.SCREAM_LABEL, hit!!.label)
        assertEquals(0.97f, hit.score, 1e-6f)
    }

    @Test
    fun hitsTooFarApartDoNotFire() {
        val d = DistressDecider()
        assertNull(d.update(0.95f, quiet))
        repeat(3) { assertNull(d.update(0.1f, quiet)) }  // first hit slides out of the 4-frame window
        assertNull(d.update(0.95f, quiet))
    }

    @Test
    fun scoreJustBelowThresholdIsNotAHit() {
        val d = DistressDecider()
        repeat(6) { assertNull(d.update(0.92f, quiet)) }
    }

    @Test
    fun glassUsesYamnetScoreAndReportsItsLabel() {
        val d = DistressDecider()
        assertNull(d.update(0.1f, mapOf("Glass" to 0.6f)))
        val hit = d.update(0.1f, mapOf("Glass" to 0.2f, "Shatter" to 0.5f))
        assertEquals(Detection("Shatter", 0.5f), hit)
    }

    @Test
    fun screamAndGlassAreCountedSeparately() {
        val d = DistressDecider()
        assertNull(d.update(0.95f, quiet))              // 1 scream hit
        assertNull(d.update(0.1f, mapOf("Glass" to 0.6f))) // 1 glass hit: no single signal has 2 yet
    }

    @Test
    fun windowResetsAfterAnAlarm() {
        val d = DistressDecider()
        d.update(0.95f, quiet)
        assertNotNull(d.update(0.95f, quiet))
        assertNull(d.update(0.95f, quiet))  // needs two fresh hits again
    }
}
