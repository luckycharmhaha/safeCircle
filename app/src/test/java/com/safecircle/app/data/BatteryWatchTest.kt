package com.safecircle.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryWatchTest {
    private fun on(percent: Int) = BatteryState(percent, charging = false)

    @Test fun `no warning above 20 percent`() =
        assertNull(BatteryWatch().update(on(21), sharing = true))

    @Test fun `20 percent warns the user once`() {
        val w = BatteryWatch()
        assertEquals(BatteryAction.WARN_SELF, w.update(on(20), sharing = true))
        assertNull(w.update(on(19), sharing = true))
        assertNull(w.update(on(15), sharing = true))
    }

    @Test fun `10 percent tells the circle once`() {
        val w = BatteryWatch()
        w.update(on(20), sharing = true)
        assertEquals(BatteryAction.WARN_CIRCLE, w.update(on(10), sharing = true))
        assertNull(w.update(on(5), sharing = true))
        assertNull(w.update(on(1), sharing = true))
    }

    @Test fun `starting at 8 percent tells the circle straight away, without a separate 20 percent warning`() {
        val w = BatteryWatch()
        assertEquals(BatteryAction.WARN_CIRCLE, w.update(on(8), sharing = true))
        assertNull(w.update(on(7), sharing = true))
    }

    @Test fun `not sharing means the circle is not told, only the user`() {
        val w = BatteryWatch()
        assertEquals(BatteryAction.WARN_SELF, w.update(on(9), sharing = false))
        assertNull(w.update(on(8), sharing = false))
    }

    @Test fun `circle is told if sharing starts while the battery is already low`() {
        val w = BatteryWatch()
        w.update(on(9), sharing = false)
        assertEquals(BatteryAction.WARN_CIRCLE, w.update(on(9), sharing = true))
    }

    @Test fun `no warnings while charging`() {
        val w = BatteryWatch()
        assertNull(w.update(BatteryState(5, charging = true), sharing = true))
    }

    @Test fun `unplugging at a low level still warns`() {
        val w = BatteryWatch()
        w.update(BatteryState(9, charging = true), sharing = true)
        assertEquals(BatteryAction.WARN_CIRCLE, w.update(on(9), sharing = true))
    }

    @Test fun `short charge to 25 percent does not repeat the warnings`() {
        val w = BatteryWatch()
        w.update(on(10), sharing = true)
        w.update(BatteryState(25, charging = true), sharing = true)
        assertNull(w.update(on(20), sharing = true))
        assertNull(w.update(on(10), sharing = true))
    }

    @Test fun `charging above 30 percent lets the warnings come again`() {
        val w = BatteryWatch()
        w.update(on(10), sharing = true)
        w.update(BatteryState(31, charging = true), sharing = true)
        assertEquals(BatteryAction.WARN_SELF, w.update(on(20), sharing = true))
        assertEquals(BatteryAction.WARN_CIRCLE, w.update(on(10), sharing = true))
    }
}
