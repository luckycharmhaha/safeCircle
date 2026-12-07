package com.safecircle.app.data

import com.safecircle.app.data.JourneyRules.MINUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyRulesTest {
    // Destination: India Gate, New Delhi. 0.001° of latitude ≈ 111 m.
    private val home = Journey("Home", 28.6129, 77.2295, startedAt = 0L, expectedBy = 30 * MINUTE)

    @Test fun `within 150 m of the destination counts as arrived`() {
        assertTrue(JourneyRules.hasArrived(home, home.destLat + 0.001, home.destLng))   // ~111 m
        assertFalse(JourneyRules.hasArrived(home, home.destLat + 0.002, home.destLng))  // ~222 m
    }

    @Test fun `late only after the 10 minute grace period`() {
        assertFalse(JourneyRules.isLate(home.expectedBy, home.expectedBy + 9 * MINUTE))
        assertTrue(JourneyRules.isLate(home.expectedBy, home.expectedBy + 11 * MINUTE))
    }

    @Test fun `circle members warn later than the traveller's own phone`() {
        val t = home.expectedBy + 12 * MINUTE
        assertTrue(JourneyRules.isLate(home.expectedBy, t))
        assertFalse(JourneyRules.isOverdueForWatchers(home.expectedBy, t))
        assertTrue(JourneyRules.isOverdueForWatchers(home.expectedBy, home.expectedBy + 16 * MINUTE))
    }

    @Test fun `suggested time grows with distance and is one of the options`() {
        assertEquals(10, JourneyRules.suggestMinutes(500.0))     // short walk
        assertEquals(30, JourneyRules.suggestMinutes(4_000.0))   // 4 km: 23 + 5 = 28 -> 30
        assertEquals(120, JourneyRules.suggestMinutes(80_000.0)) // very far: the longest option
        assertTrue(JourneyRules.suggestMinutes(7_000.0) in JourneyRules.ARRIVE_OPTIONS)
    }

    @Test fun `standing still for 15 minutes is stuck`() {
        val s = StillnessTracker()
        s.reset(0L)
        s.update(home.destLat, home.destLng, 0L)
        s.update(home.destLat + 0.0002, home.destLng, 10 * MINUTE) // ~22 m: still "the same place"
        assertFalse(s.isStuck(14 * MINUTE))
        assertTrue(s.isStuck(15 * MINUTE))
    }

    @Test fun `moving resets the stuck timer`() {
        val s = StillnessTracker()
        s.reset(0L)
        s.update(home.destLat, home.destLng, 0L)
        s.update(home.destLat + 0.001, home.destLng, 10 * MINUTE) // ~111 m: moved
        assertFalse(s.isStuck(20 * MINUTE))
        assertTrue(s.isStuck(25 * MINUTE))
    }

    @Test fun `no position at all for 15 minutes also asks`() {
        val s = StillnessTracker()
        s.reset(5 * MINUTE) // journey started, then no GPS (e.g. metro tunnel)
        assertTrue(s.isStuck(20 * MINUTE))
    }

    @Test fun `sharing timer is put back after a journey, unless it ran out`() {
        val sharing = LocationSharing()
        sharing.restore(100 * MINUTE, now = 50 * MINUTE)
        assertEquals(100 * MINUTE, sharing.until.value)
        sharing.restore(40 * MINUTE, now = 50 * MINUTE)
        assertNull(sharing.until.value)
    }
}
