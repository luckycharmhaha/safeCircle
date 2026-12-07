package com.safecircle.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.safecircle.app.data.model.AlertType
import com.safecircle.app.data.repo.AlertRepository
import com.safecircle.app.data.repo.AuthRepository
import com.safecircle.app.data.repo.GroupRepository
import com.safecircle.app.data.repo.LocationRepository
import com.safecircle.app.service.GuardianService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one place that starts, changes and ends this user's journey. GuardianService does the
 * watching (arrived? late? stuck?) and calls back in here; the Map screen shows the state.
 *
 * While a journey runs, location is shared until arrival (the sharing timer is set aside and
 * put back afterwards).
 */
class JourneyManager(
    private val context: Context,
    private val auth: AuthRepository,
    private val groups: GroupRepository,
    private val locations: LocationRepository,
    private val sharing: LocationSharing,
    private val alerts: AlertRepository,
) {
    private val _active = MutableStateFlow<Journey?>(null)
    val active: StateFlow<Journey?> = _active.asStateFlow()

    private val _check = MutableStateFlow<JourneyCheck?>(null)
    val check: StateFlow<JourneyCheck?> = _check.asStateFlow()

    /** The sharing timer from before the journey, put back when it ends. */
    private var sharingBefore: Long? = null

    /** Returns false if it can't start (no location permission yet). */
    suspend fun start(destName: String, destLat: Double, destLng: Double, minutes: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false
        val journey = Journey(destName, destLat, destLng, startedAt = now, expectedBy = now + minutes * JourneyRules.MINUTE)
        if (_active.value == null) sharingBefore = sharing.until.value
        _active.value = journey
        _check.value = null
        sharing.start(LocationSharing.FOREVER_MINUTES)
        publish(journey)
        if (!GuardianService.running.value) runCatching { GuardianService.start(context) }
        return true
    }

    /** "+15 min": expected later. Also clears an open "Are you OK?" check about being late. */
    suspend fun extend(ms: Long = JourneyRules.SNOOZE_MS, now: Long = System.currentTimeMillis()) {
        val j = _active.value ?: return
        // Never leave the new time in the past, or the user would be "late" again straight away.
        val updated = j.copy(expectedBy = maxOf(j.expectedBy, now) + ms)
        _active.value = updated
        if (_check.value?.problem == JourneyProblem.LATE) _check.value = null
        publish(updated)
    }

    fun startCheck(problem: JourneyProblem, now: Long = System.currentTimeMillis()) {
        _check.value = JourneyCheck(problem, now + JourneyRules.CHECK_RESPONSE_MS)
    }

    /** "I'm OK". Returns what the check was about (the service resets its stillness timer for STUCK). */
    suspend fun answerOk(now: Long = System.currentTimeMillis()): JourneyProblem? {
        val problem = _check.value?.problem ?: return null
        _check.value = null
        if (problem == JourneyProblem.LATE) extend(JourneyRules.SNOOZE_MS, now)
        return problem
    }

    /** The alarm went out: stop asking for the rest of this journey (arrival is still noticed). */
    fun markAlarmed() {
        _check.value = null
        _active.value = _active.value?.copy(alarmed = true)
    }

    /** Within reach of the destination: tell the circle, then end the journey. */
    suspend fun arrived() {
        val j = _active.value ?: return
        val uid = auth.currentUser?.uid ?: return
        _active.value = null // first, so a second position fix can't announce it twice
        alerts.create(myGroupIds(uid), uid, auth.displayName, AlertType.ARRIVED, 1f, j.destLat, j.destLng)
        finish(uid)
    }

    /** "End journey" from the Map screen. */
    suspend fun cancel() {
        val uid = auth.currentUser?.uid ?: return
        if (_active.value == null) return
        _active.value = null
        finish(uid)
    }

    /** Guardian mode is being switched off: end without waiting for the network. */
    fun abandon(uid: String, groupIds: List<String>) {
        if (_active.value == null) return
        _active.value = null
        _check.value = null
        locations.setJourney(uid, groupIds, null)
    }

    private suspend fun finish(uid: String) {
        _check.value = null
        locations.setJourney(uid, myGroupIds(uid), null)
        sharing.restore(sharingBefore)
        sharingBefore = null
    }

    private suspend fun publish(j: Journey) {
        val uid = auth.currentUser?.uid ?: return
        locations.setJourney(uid, myGroupIds(uid), j)
    }

    private suspend fun myGroupIds(uid: String): List<String> =
        withTimeoutOrNull(4_000) { runCatching { groups.myGroupIds(uid) }.getOrNull() }.orEmpty()
}
