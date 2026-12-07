package com.safecircle.app.data

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Small location maths in plain Kotlin (no Android classes), so it can be unit tested. */
object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Distance in metres between two points (haversine formula). */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Send a new position when the user moved [MIN_MOVE_M], or as a heartbeat every [HEARTBEAT_MS]. */
    const val MIN_MOVE_M = 5.0
    const val HEARTBEAT_MS = 60_000L

    /**
     * Should this new fix be written to Firestore? Moving: yes (about every 10 s). Standing still:
     * once a minute, so the circle can tell "not moving" apart from "phone went quiet".
     */
    fun shouldPublish(
        lastLat: Double?, lastLng: Double?, lastSentAt: Long,
        lat: Double, lng: Double, now: Long,
    ): Boolean {
        if (lastLat == null || lastLng == null) return true
        if (now - lastSentAt >= HEARTBEAT_MS) return true
        return distanceMeters(lastLat, lastLng, lat, lng) >= MIN_MOVE_M
    }
}
