package com.safecircle.app.data.repo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.android.gms.tasks.Task
import com.safecircle.app.data.BatteryState
import com.safecircle.app.data.Journey
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.model.TrailPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

/**
 * Wraps Google's Fused Location Provider (blends GPS, Wi-Fi and cell for accuracy vs. battery)
 * and publishes the user's position to every circle they belong to.
 * Callers must hold the location permission; the UI requests it before using this class.
 */
class LocationRepository(context: Context, private val db: FirebaseFirestore) {

    private val fused = LocationServices.getFusedLocationProviderClient(context)

    @Volatile
    var lastKnown: Location? = null
        private set

    @SuppressLint("MissingPermission")
    fun updates(intervalMs: Long = 10_000): Flow<Location> = callbackFlow {
        // No minimum distance: the caller decides what to send (see Geo.shouldPublish), so a
        // phone standing still still sends a heartbeat and doesn't look "gone quiet".
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs).build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { lastKnown = it; trySend(it) }
            }
        }
        fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        awaitClose { fused.removeLocationUpdates(callback) }
    }

    /** Best location we can get within a few seconds: fresh fix, else cached, else null. */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(): Location? {
        lastKnown?.let { if (System.currentTimeMillis() - it.time < 60_000) return it }
        val fresh = withTimeoutOrNull(6_000) {
            runCatching { fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await() }.getOrNull()
        }
        return (fresh ?: runCatching { fused.lastLocation.await() }.getOrNull())?.also { lastKnown = it }
    }

    /**
     * Fire-and-forget write of this user's position into each circle.
     * [until] is LocationSharing's end time: null or FOREVER = no end ("until I stop", or an SOS).
     */
    fun publish(
        uid: String, name: String, groupIds: List<String>, location: Location,
        sos: Boolean? = null, until: Long? = null, trail: List<TrailPoint>? = null,
        battery: BatteryState? = null,
    ) {
        if (groupIds.isEmpty()) return
        val data = mutableMapOf<String, Any?>(
            "uid" to uid,
            "name" to name,
            "lat" to location.latitude,
            "lng" to location.longitude,
            "accuracy" to location.accuracy,
            "sharing" to true,
            "sharingUntil" to until?.takeIf { it != LocationSharing.FOREVER }?.let { Timestamp(Date(it)) },
            "stoppedAt" to null,
            "phoneOffAt" to null, // sending again = the phone is on
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (battery != null) { data["battery"] = battery.percent; data["charging"] = battery.charging }
        if (sos != null) data["sos"] = sos
        if (trail != null) data["trail"] = trail.map { mapOf("lat" to it.lat, "lng" to it.lng, "t" to it.t) }
        val batch = db.batch()
        groupIds.forEach { gid ->
            batch.set(db.collection("groups").document(gid).collection("locations").document(uid), data, SetOptions.merge())
        }
        batch.commit()
    }

    /**
     * Sharing ended. The last position stays, so the circle sees a faded dot
     * "stopped sharing at <time>" where the user was last seen. The trail is deleted.
     */
    fun stopSharing(uid: String, groupIds: List<String>) {
        if (groupIds.isEmpty()) return
        val data = mapOf(
            "sharing" to false,
            "sharingUntil" to null,
            "stoppedAt" to FieldValue.serverTimestamp(),
            "trail" to FieldValue.delete(),
        )
        val batch = db.batch()
        groupIds.forEach { gid ->
            batch.set(db.collection("groups").document(gid).collection("locations").document(uid), data, SetOptions.merge())
        }
        batch.commit()
    }

    /**
     * The phone is switching off: its last message. The dot stays where it is (sharing is NOT
     * stopped), so the circle sees "Phone switched off at 10:12 PM (battery 2%)" there, and a
     * journey stays visible so circle members are still warned if the user doesn't arrive.
     * Returns the write, so the caller can wait the few seconds Android gives it.
     */
    fun markPhoneOff(uid: String, groupIds: List<String>, battery: BatteryState?): Task<Void>? {
        if (groupIds.isEmpty()) return null
        val data = mutableMapOf<String, Any>("phoneOffAt" to FieldValue.serverTimestamp())
        if (battery != null) { data["battery"] = battery.percent; data["charging"] = battery.charging }
        val batch = db.batch()
        groupIds.forEach { gid ->
            batch.set(db.collection("groups").document(gid).collection("locations").document(uid), data, SetOptions.merge())
        }
        return batch.commit()
    }

    /** Shows the journey (destination + expected time) to the circles, or removes it when [journey] is null. */
    fun setJourney(uid: String, groupIds: List<String>, journey: Journey?) {
        if (groupIds.isEmpty()) return
        val value: Any = journey?.let {
            mapOf(
                "destName" to it.destName, "destLat" to it.destLat, "destLng" to it.destLng,
                "startedAt" to it.startedAt, "expectedBy" to it.expectedBy,
            )
        } ?: FieldValue.delete()
        val batch = db.batch()
        groupIds.forEach { gid ->
            batch.set(db.collection("groups").document(gid).collection("locations").document(uid), mapOf("journey" to value), SetOptions.merge())
        }
        batch.commit()
    }

    fun setSosFlag(uid: String, groupIds: List<String>, sos: Boolean) {
        if (groupIds.isEmpty()) return
        val batch = db.batch()
        groupIds.forEach { gid ->
            batch.set(db.collection("groups").document(gid).collection("locations").document(uid), mapOf("sos" to sos), SetOptions.merge())
        }
        batch.commit()
    }
}
