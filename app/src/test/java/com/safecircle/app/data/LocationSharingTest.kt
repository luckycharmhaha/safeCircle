package com.safecircle.app.data

import com.safecircle.app.data.LocationSharing.Companion.FOREVER
import com.safecircle.app.data.LocationSharing.Companion.MINUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationSharingTest {
    private val now = 1_000_000_000L

    @Test fun `default choice is one hour`() {
        val s = LocationSharing()
        s.start(LocationSharing.DEFAULT_MINUTES, now)
        assertEquals(now + 60 * MINUTE, s.until.value)
    }

    @Test fun `until I stop never ends`() {
        val s = LocationSharing()
        s.start(LocationSharing.FOREVER_MINUTES, now)
        assertEquals(FOREVER, s.until.value)
        assertTrue(LocationSharing.isSharing(s.until.value, sos = false, now = now + 365L * 24 * 60 * MINUTE))
    }

    @Test fun `sharing ends when the time is up`() {
        val until = now + 30 * MINUTE
        assertTrue(LocationSharing.isSharing(until, sos = false, now = until - 1))
        assertFalse(LocationSharing.isSharing(until, sos = false, now = until))
        assertFalse(LocationSharing.isSharing(null, sos = false, now = now))
    }

    @Test fun `SOS keeps sharing after the timer ran out`() {
        assertTrue(LocationSharing.isSharing(now - MINUTE, sos = true, now = now))
        assertTrue(LocationSharing.isSharing(null, sos = true, now = now))
    }

    @Test fun `extend adds to the running timer`() {
        assertEquals(now + 50 * MINUTE, LocationSharing.extendedUntil(now + 20 * MINUTE, 30, now))
    }

    @Test fun `extend after the end starts again from now`() {
        assertEquals(now + 30 * MINUTE, LocationSharing.extendedUntil(now - 5 * MINUTE, 30, now))
        assertEquals(now + 30 * MINUTE, LocationSharing.extendedUntil(null, 30, now))
    }

    @Test fun `extend leaves until-I-stop alone`() {
        assertEquals(FOREVER, LocationSharing.extendedUntil(FOREVER, 30, now))
    }

    @Test fun `stop clears the timer`() {
        val s = LocationSharing()
        s.start(60, now)
        s.stop()
        assertNull(s.until.value)
    }

    @Test fun `a fresh timer shows its own duration, not one more minute`() {
        val s = LocationSharing()
        s.start(15, now)
        // A moment after starting it must read 15 min (the bug read the clock 10 s too early -> 16 min).
        assertEquals("15 min left", LocationSharing.remainingText(s.until.value!!, now + 50))
        s.start(60, now)
        assertEquals("1 hr left", LocationSharing.remainingText(s.until.value!!, now + 50))
    }

    @Test fun `labels and time left`() {
        assertEquals("15 min", LocationSharing.label(15))
        assertEquals("1 hr", LocationSharing.label(60))
        assertEquals("1 hr 30 min", LocationSharing.label(90))
        assertEquals("Until I stop", LocationSharing.label(LocationSharing.FOREVER_MINUTES))
        // Rounded up: 41 min 10 s left shows as 42 min.
        assertEquals("42 min left", LocationSharing.remainingText(now + 41 * MINUTE + 10_000, now))
    }
}
