package com.safecircle.app.data

import kotlin.math.ceil

/**
 * Journey mode ("track me home"): the user says where they're going and by when.
 * The app then watches by itself and only bothers people when something looks wrong.
 */
data class Journey(
    val destName: String,
    val destLat: Double,
    val destLng: Double,
    val startedAt: Long,
    /** When the user expects to arrive (epoch ms). "+15 min" moves it later. */
    val expectedBy: Long,
    /** True once an alarm went out, so the user isn't asked again on this journey. */
    val alarmed: Boolean = false,
)

/** What the "Are you OK?" check is about. */
enum class JourneyProblem { LATE, STUCK }

/** An unanswered "Are you OK?" check: no answer by [deadline] = alert the circle + SMS. */
data class JourneyCheck(val problem: JourneyProblem, val deadline: Long)

object JourneyRules {
    const val MINUTE = 60_000L

    /** Within this distance of the destination counts as arrived (GPS is often 20-50 m off). */
    const val ARRIVE_RADIUS_M = 150.0

    /** Starting closer than this makes no sense: you're already there. */
    const val MIN_TRIP_M = 300.0

    /** Late = not arrived this long after the expected time. */
    const val GRACE_MS = 10 * MINUTE

    /** Stuck = not moved more than [STUCK_RADIUS_M] for this long. */
    const val STUCK_MS = 15 * MINUTE
    const val STUCK_RADIUS_M = 50.0

    /** How long the user has to answer "Are you OK?" before the alarm goes out. */
    const val CHECK_RESPONSE_MS = 2 * MINUTE

    /** "I'm OK" when late gives this much more time. */
    const val SNOOZE_MS = 15 * MINUTE

    /**
     * Circle members' phones warn only after this extra wait, so the traveller's own phone
     * (with its "Are you OK?" check) gets the first chance. They matter when that phone is dead.
     */
    const val WATCHER_EXTRA_MS = CHECK_RESPONSE_MS + 3 * MINUTE

    /** Choices for "I'll be there in…". */
    val ARRIVE_OPTIONS = listOf(10, 15, 20, 30, 45, 60, 90, 120)

    fun hasArrived(j: Journey, lat: Double, lng: Double): Boolean =
        Geo.distanceMeters(lat, lng, j.destLat, j.destLng) <= ARRIVE_RADIUS_M

    fun isLate(expectedBy: Long, now: Long): Boolean = now > expectedBy + GRACE_MS

    /** Circle members' phones: is someone else's journey overdue (and their phone apparently silent)? */
    fun isOverdueForWatchers(expectedBy: Long, now: Long): Boolean = now > expectedBy + GRACE_MS + WATCHER_EXTRA_MS

    /**
     * A first guess at the travel time: straight-line distance × 1.4 (roads aren't straight)
     * at 15 km/h (city traffic, or a brisk mix of walking and auto), plus 5 minutes, rounded
     * up to one of [ARRIVE_OPTIONS]. The user can always change it.
     */
    fun suggestMinutes(distanceM: Double): Int {
        val minutes = ceil(distanceM * 1.4 / 15_000.0 * 60.0).toInt() + 5
        return ARRIVE_OPTIONS.firstOrNull { it >= minutes } ?: ARRIVE_OPTIONS.last()
    }
}

/**
 * Notices "hasn't moved for a while": remembers where the user was when they last moved more
 * than [JourneyRules.STUCK_RADIUS_M], and since when. Synchronized: GPS fixes and the
 * timer call it from different threads.
 */
class StillnessTracker {
    private var anchorLat: Double? = null
    private var anchorLng: Double? = null
    private var anchorAt: Long? = null // null = journey not started

    @Synchronized
    fun reset(now: Long) {
        anchorLat = null; anchorLng = null; anchorAt = now
    }

    @Synchronized
    fun update(lat: Double, lng: Double, now: Long) {
        val aLat = anchorLat
        val aLng = anchorLng
        if (aLat == null || aLng == null || Geo.distanceMeters(aLat, aLng, lat, lng) > JourneyRules.STUCK_RADIUS_M) {
            anchorLat = lat; anchorLng = lng; anchorAt = now
        }
    }

    /**
     * True when the user hasn't moved for [JourneyRules.STUCK_MS]. Also true when no position
     * arrived at all for that long (e.g. in a metro tunnel): then it's worth asking too.
     */
    @Synchronized
    fun isStuck(now: Long): Boolean = anchorAt?.let { now - it >= JourneyRules.STUCK_MS } ?: false
}
