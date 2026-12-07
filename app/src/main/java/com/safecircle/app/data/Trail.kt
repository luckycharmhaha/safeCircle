package com.safecircle.app.data

import com.safecircle.app.data.model.TrailPoint

/**
 * The recent path a member walked, kept as a small array inside their location document
 * (no extra Firestore writes: it travels with the position updates that are sent anyway).
 */
object Trail {
    /** Keep at most this many points: 100 × 25 m = at least the last 2.5 km. */
    const val MAX_POINTS = 100

    /** A new point only after moving this far, so standing still doesn't fill the trail. */
    const val MIN_SPACING_M = 25.0

    /** Fixes less accurate than this are skipped, or GPS jitter draws zigzags. */
    const val MAX_ACCURACY_M = 50f

    /** Returns the trail with the new fix added, or the same list if the fix isn't worth keeping. */
    fun add(trail: List<TrailPoint>, lat: Double, lng: Double, accuracyM: Float, timeMs: Long): List<TrailPoint> {
        if (accuracyM > MAX_ACCURACY_M) return trail
        val last = trail.lastOrNull()
        if (last != null && Geo.distanceMeters(last.lat, last.lng, lat, lng) < MIN_SPACING_M) return trail
        return (trail + TrailPoint(lat, lng, timeMs)).takeLast(MAX_POINTS)
    }
}
