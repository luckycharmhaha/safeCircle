package com.safecircle.app.data.repo

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.safecircle.app.data.model.Group
import com.safecircle.app.data.model.MemberLocation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

/** Private "circles" of people who can see each other's live location and alerts. */
class GroupRepository(private val db: FirebaseFirestore) {

    private val groups = db.collection("groups")

    fun myGroups(uid: String): Flow<List<Group>> = callbackFlow {
        val reg = groups.whereArrayContains("memberIds", uid).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents.orEmpty().mapNotNull { it.toObject(Group::class.java)?.copy(id = it.id) })
        }
        awaitClose { reg.remove() }
    }

    /** One-shot read of the user's circle ids (served from the offline cache when there is no network). */
    suspend fun myGroupIds(uid: String): List<String> =
        groups.whereArrayContains("memberIds", uid).get().await().documents.map { it.id }

    suspend fun createGroup(uid: String, name: String): Group {
        val doc = groups.document()
        val group = Group(id = doc.id, name = name.trim(), code = newJoinCode(), ownerId = uid, memberIds = listOf(uid))
        doc.set(
            mapOf(
                "name" to group.name,
                "code" to group.code,
                "ownerId" to uid,
                "memberIds" to listOf(uid),
            )
        ).await()
        addToUser(uid, doc.id)
        return group
    }

    /** Looks up a circle by its join code without joining it (for the invite-link dialog). */
    suspend fun findByCode(rawCode: String): Group? {
        val doc = groups.whereEqualTo("code", rawCode.trim().uppercase()).limit(1).get().await()
            .documents.firstOrNull() ?: return null
        return doc.toObject(Group::class.java)?.copy(id = doc.id)
    }

    suspend fun joinGroup(uid: String, rawCode: String): Group {
        val code = rawCode.trim().uppercase()
        val doc = groups.whereEqualTo("code", code).limit(1).get().await().documents.firstOrNull()
            ?: throw IllegalArgumentException("No circle found with code $code")
        val group = doc.toObject(Group::class.java)!!.copy(id = doc.id)
        if (uid !in group.memberIds) {
            doc.reference.update("memberIds", FieldValue.arrayUnion(uid)).await()
        }
        addToUser(uid, doc.id)
        return group
    }

    suspend fun leaveGroup(uid: String, groupId: String) {
        groups.document(groupId).collection("locations").document(uid).delete().await()
        groups.document(groupId).update("memberIds", FieldValue.arrayRemove(uid)).await()
        db.collection("users").document(uid).update("groupIds", FieldValue.arrayRemove(groupId)).await()
    }

    fun memberLocations(groupId: String): Flow<List<MemberLocation>> = callbackFlow {
        val reg = groups.document(groupId).collection("locations").addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            // ESTIMATE: a server timestamp that hasn't reached the server yet (e.g. offline) reads as the
            // phone's own time instead of null, so "stopped sharing at <time>" works offline too.
            trySend(snap?.documents.orEmpty().mapNotNull {
                it.toObject(MemberLocation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            })
        }
        awaitClose { reg.remove() }
    }

    /** Members of a circle who are on a journey right now (for the "hasn't arrived" check). */
    fun journeys(groupId: String): Flow<List<MemberLocation>> = callbackFlow {
        val reg = groups.document(groupId).collection("locations")
            .whereGreaterThan("journey.expectedBy", 0)
            .addSnapshotListener { snap, err ->
                if (err != null) { close(err); return@addSnapshotListener }
                trySend(snap?.documents.orEmpty().mapNotNull {
                    it.toObject(MemberLocation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                })
            }
        awaitClose { reg.remove() }
    }

    private suspend fun addToUser(uid: String, groupId: String) {
        db.collection("users").document(uid)
            .set(mapOf("groupIds" to FieldValue.arrayUnion(groupId)), SetOptions.merge())
            .await()
    }

    private fun newJoinCode(): String {
        // No 0/O/1/I so codes are easy to read out loud.
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        return (1..6).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }
}
