package com.safecircle.app.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.Exclude

/*
 * Firestore layout
 *
 *  users/{uid}                         name, email, groupIds[]
 *  users/{uid}/contacts/{contactId}    name, phone          (emergency contacts, get SMS)
 *  groups/{groupId}                    name, code, ownerId, memberIds[]
 *  groups/{groupId}/locations/{uid}    live position of each member
 *  groups/{groupId}/alerts/{alertId}   SOS / auto-detected danger events
 *
 * Every class has default values so Firestore can build it with toObject().
 */

data class Group(
    val id: String = "",
    val name: String = "",
    val code: String = "",
    val ownerId: String = "",
    val memberIds: List<String> = emptyList(),
)

data class MemberLocation(
    val uid: String = "",
    val name: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val accuracy: Float = 0f,
    val sos: Boolean = false,
    val updatedAt: Timestamp? = null,
)

data class Contact(
    val id: String = "",
    val name: String = "",
    val phone: String = "",
)

data class Alert(
    val id: String = "",
    val groupId: String = "",
    val uid: String = "",
    val name: String = "",
    val type: String = AlertType.MANUAL.name,
    val confidence: Float = 1f,
    val lat: Double? = null,
    val lng: Double? = null,
    val createdAt: Timestamp? = null,
) {
    @get:Exclude
    val alertType: AlertType get() = runCatching { AlertType.valueOf(type) }.getOrDefault(AlertType.MANUAL)
}

enum class AlertType(val label: String) {
    MANUAL("Manual SOS"),
    SCREAM("Scream / distress sound detected"),
    FALL("Hard fall detected"),
    STRUGGLE("Violent shaking / struggle detected"),
    SAFE("Marked safe"),
}
