package com.safecircle.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    // India Gate, New Delhi
    private val lat = 28.6129
    private val lng = 77.2295

    @Test fun `distance of about 111 m for 0_001 degree of latitude`() {
        assertEquals(111.2, Geo.distanceMeters(lat, lng, lat + 0.001, lng), 0.5)
    }

    @Test fun `first fix is always sent`() {
        assertTrue(Geo.shouldPublish(null, null, 0L, lat, lng, now = 5_000))
    }

    @Test fun `standing still is not sent again within a minute`() {
        assertFalse(Geo.shouldPublish(lat, lng, 0L, lat + 0.00001, lng, now = 30_000)) // ~1 m
    }

    @Test fun `standing still sends a heartbeat after a minute`() {
        assertTrue(Geo.shouldPublish(lat, lng, 0L, lat, lng, now = 60_000))
    }

    @Test fun `moving is sent straight away`() {
        assertTrue(Geo.shouldPublish(lat, lng, 0L, lat + 0.0001, lng, now = 10_000)) // ~11 m
    }
}
