package com.safecircle.app.data.repo

import com.google.firebase.firestore.FirebaseFirestore
import com.safecircle.app.data.model.Contact
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/** Emergency contacts: people who get an SMS on SOS, even if they don't have the app. */
class ContactRepository(private val db: FirebaseFirestore) {

    private fun col(uid: String) = db.collection("users").document(uid).collection("contacts")

    fun contacts(uid: String): Flow<List<Contact>> = callbackFlow {
        val reg = col(uid).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents.orEmpty().mapNotNull { it.toObject(Contact::class.java)?.copy(id = it.id) })
        }
        awaitClose { reg.remove() }
    }

    /** One-shot read. Firestore falls back to its offline cache when there is no network. */
    suspend fun getContacts(uid: String): List<Contact> =
        col(uid).get().await().documents.mapNotNull { it.toObject(Contact::class.java)?.copy(id = it.id) }

    suspend fun add(uid: String, name: String, phone: String) {
        col(uid).add(mapOf("name" to name.trim(), "phone" to phone.trim())).await()
    }

    suspend fun delete(uid: String, contactId: String) {
        col(uid).document(contactId).delete().await()
    }
}
