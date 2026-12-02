package com.safecircle.app.data.repo

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.safecircle.app.data.model.Alert
import com.safecircle.app.data.model.AlertType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

class AlertRepository(private val db: FirebaseFirestore) {

    private fun col(groupId: String) = db.collection("groups").document(groupId).collection("alerts")

    /**
     * Writes one alert into each of the user's circles. Not awaited on purpose: Firestore
     * queues the write offline and syncs later, while the caller (SOS) must never block.
     */
    fun create(groupIds: List<String>, uid: String, name: String, type: AlertType, confidence: Float, lat: Double?, lng: Double?) {
        val now = Timestamp.now()
        groupIds.forEach { gid ->
            col(gid).add(
                mapOf(
                    "groupId" to gid,
                    "uid" to uid,
                    "name" to name,
                    "type" to type.name,
                    "confidence" to confidence,
                    "lat" to lat,
                    "lng" to lng,
                    "createdAt" to now,
                )
            )
        }
    }

    fun alerts(groupId: String): Flow<List<Alert>> = callbackFlow {
        val reg = col(groupId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(20)
            .addSnapshotListener { snap, err ->
                if (err != null) { close(err); return@addSnapshotListener }
                trySend(snap?.documents.orEmpty().mapNotNull { it.toObject(Alert::class.java)?.copy(id = it.id) })
            }
        awaitClose { reg.remove() }
    }

    /** Merged, newest-first feed of alerts across all of a user's circles. */
    fun alertsForGroups(groupIds: List<String>): Flow<List<Alert>> =
        if (groupIds.isEmpty()) flowOf(emptyList())
        else combine(groupIds.map { alerts(it) }) { lists ->
            lists.flatMap { it }.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }
}
