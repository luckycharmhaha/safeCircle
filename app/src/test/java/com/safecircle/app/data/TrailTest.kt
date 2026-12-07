package com.safecircle.app.data

import com.safecircle.app.data.model.TrailPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TrailTest {
    private val lat = 28.6129
    private val lng = 77.2295
    private val step = 0.0003 // ~33 m of latitude

    @Test fun `first good fix starts the trail`() {
        assertEquals(1, Trail.add(emptyList(), lat, lng, 10f, 0L).size)
    }

    @Test fun `standing still adds nothing`() {
        val t = listOf(TrailPoint(lat, lng, 0L))
        assertSame(t, Trail.add(t, lat + 0.00005, lng, 10f, 1_000L)) // ~5 m
    }

    @Test fun `walking adds a point`() {
        val t = listOf(TrailPoint(lat, lng, 0L))
        assertEquals(2, Trail.add(t, lat + step, lng, 10f, 1_000L).size)
    }

    @Test fun `inaccurate fixes are skipped`() {
        assertEquals(0, Trail.add(emptyList(), lat, lng, 120f, 0L).size)
    }

    @Test fun `trail keeps only the newest points`() {
        var t = emptyList<TrailPoint>()
        repeat(Trail.MAX_POINTS + 20) { i -> t = Trail.add(t, lat + i * step, lng, 10f, i.toLong()) }
        assertEquals(Trail.MAX_POINTS, t.size)
        assertEquals((Trail.MAX_POINTS + 19).toLong(), t.last().t)
        assertEquals(20L, t.first().t)
    }
}
