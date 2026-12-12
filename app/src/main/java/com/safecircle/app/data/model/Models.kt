package com.safecircle.app.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.Exclude
import com.safecircle.app.data.BatteryRules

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

/**
 * One member's position in a circle. When sharing stops the last position is kept and
 * [stoppedAt] is set, so the map shows a faded dot "stopped sharing at 9:40 PM" there.
 */
data class MemberLocation(
    val uid: String = "",
    val name: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    val accuracy: Float = 0f,
    val sos: Boolean = false,
    val sharing: Boolean = false,
    /** When sharing is planned to end. null while sharing = "until I stop" (or during an SOS). */
    val sharingUntil: Timestamp? = null,
    val stoppedAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
    /** Recent path while sharing, oldest first. Cleared when sharing stops. */
    val trail: List<TrailPoint> = emptyList(),
    /** Set while the member is on a journey ("track me home"). */
    val journey: JourneyInfo? = null,
    /** Battery % at the last update (null: an older app version that doesn't send it). */
    val battery: Int? = null,
    val charging: Boolean = false,
    /** Set when the phone was switched off while sharing (its last message before going dark). */
    val phoneOffAt: Timestamp? = null,
) {
    /** How the map shows this member at time [now] (epoch ms). */
    fun status(now: Long): MemberStatus {
        val hasPosition = lat != null && lng != null
        // An SOS position is always shown, even if sharing stopped or the phone went quiet.
        if (sos && hasPosition) return MemberStatus.SOS
        if (!sharing || !hasPosition) return MemberStatus.STOPPED
        // The timer ran out but the phone never said so (app killed, phone off).
        if (sharingUntil != null && sharingUntil.toDate().time <= now) return MemberStatus.STOPPED
        // The phone said it was switching off: the position can't be live any more.
        if (phoneOffAt != null) return MemberStatus.STALE
        // updatedAt is null for a moment while our own write is still on its way: that's fresh.
        val age = updatedAt?.let { now - it.toDate().time } ?: 0L
        return if (age > STALE_AFTER_MS) MemberStatus.STALE else MemberStatus.LIVE
    }

    /** When sharing ended: the time the phone reported, else the planned end time. */
    @get:Exclude
    val endedAt: Timestamp? get() = stoppedAt ?: sharingUntil

    /**
     * Why a member's phone went quiet, as far as we can tell: it said it was switching off,
     * or its last battery reading was nearly empty (and not charging), or we don't know.
     */
    @get:Exclude
    val quietCause: QuietCause
        get() = when {
            phoneOffAt != null -> QuietCause.SWITCHED_OFF
            battery != null && battery <= BatteryRules.LIKELY_DEAD_PERCENT && !charging -> QuietCause.BATTERY_LIKELY_DEAD
            else -> QuietCause.UNKNOWN
        }

    companion object {
        /** Phones send at least once a minute, so 3 minutes of silence means something is wrong. */
        const val STALE_AFTER_MS = 3 * 60_000L
    }
}

enum class MemberStatus { LIVE, STALE, SOS, STOPPED }

enum class QuietCause { SWITCHED_OFF, BATTERY_LIKELY_DEAD, UNKNOWN }

/** A member's journey as the circle sees it (see data/Journey.kt for the phone's own copy). */
data class JourneyInfo(
    val destName: String = "",
    val destLat: Double = 0.0,
    val destLng: Double = 0.0,
    val startedAt: Long = 0L,
    val expectedBy: Long = 0L,
)

/** One point of a member's trail. [t] = when it was recorded (epoch ms). */
data class TrailPoint(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val t: Long = 0L,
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
    /** Battery % for LOW_BATTERY / PHONE_OFF alerts. */
    val battery: Int? = null,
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
    ARRIVED("Arrived safely"),
    JOURNEY_LATE("Didn't arrive on time"),
    JOURNEY_STUCK("Stopped moving during a journey"),
    LOW_BATTERY("Phone battery is low"),
    PHONE_OFF("Phone switched off");

    /** "Safe" and "arrived" are good news: shown in green, not as an alarm. */
    val isGoodNews: Boolean get() = this == SAFE || this == ARRIVED

    /** Worth knowing, but not a call for help (no "needs help!" headline). */
    val isWarning: Boolean get() = this == LOW_BATTERY || this == PHONE_OFF
}
