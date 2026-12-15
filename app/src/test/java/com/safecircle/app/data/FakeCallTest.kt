package com.safecircle.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeCallTest {
    @Test fun timerFormat() {
        assertEquals("0:00", FakeCallers.formatDuration(0))
        assertEquals("0:07", FakeCallers.formatDuration(7))
        assertEquals("1:23", FakeCallers.formatDuration(83))
        assertEquals("12:05", FakeCallers.formatDuration(725))
        assertEquals("0:00", FakeCallers.formatDuration(-3)) // clock skew never shows a negative time
    }

    @Test fun unknownCallerFallsBackToDefault() {
        assertEquals(FakeCallers.default, FakeCallers.byId("someone-removed"))
        assertEquals(FakeCallers.default, FakeCallers.byId(null))
        assertEquals("Dad", FakeCallers.byId("dad").name)
    }

    @Test fun delayLabels() {
        assertEquals("Right away", FakeCallers.delayLabel(0))
        assertEquals("In 30 s", FakeCallers.delayLabel(30))
        assertEquals("In 1 min", FakeCallers.delayLabel(60))
    }

    @Test fun callersSoundDifferentAndHaveSomethingToSay() {
        val voices = FakeCallers.all.map { Triple(it.voice, it.pitch, it.speed) }
        assertEquals("each caller needs its own voice", voices.size, voices.toSet().size)
        assertEquals(FakeCallers.all.size, FakeCallers.all.map { it.id }.toSet().size)
        FakeCallers.all.forEach { assertTrue(it.name, it.lines.size >= 3) }
    }
}
