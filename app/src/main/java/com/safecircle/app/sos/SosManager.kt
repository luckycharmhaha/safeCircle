package com.safecircle.app.sos

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.model.AlertType
import com.safecircle.app.data.repo.AlertRepository
import com.safecircle.app.data.repo.AuthRepository
import com.safecircle.app.data.repo.ContactRepository
import com.safecircle.app.data.repo.GroupRepository
import com.safecircle.app.data.repo.LocationRepository
import com.safecircle.app.service.GuardianService
import kotlinx.coroutines.withTimeoutOrNull

data class SosResult(val smsSent: Int, val circlesNotified: Int, val hasLocation: Boolean)

/**
 * The single place where an SOS is raised, whether by the button or by an AI detector.
 *
 * Design rule: SMS goes first because it works without internet. Every network step has a
 * timeout, so a bad connection can never stop the SMS from going out.
 */
class SosManager(
    private val context: Context,
    private val auth: AuthRepository,
    private val groups: GroupRepository,
    private val locations: LocationRepository,
    private val sharing: LocationSharing,
    private val contacts: ContactRepository,
    private val alerts: AlertRepository,
) {

    /** [extra] is added to the SMS, e.g. "Was going to Home, expected by 10:40 PM." */
    suspend fun trigger(type: AlertType, confidence: Float = 1f, extra: String? = null): SosResult {
        val user = auth.currentUser ?: return SosResult(0, 0, false)
        val name = auth.displayName
        val location = if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) locations.currentLocation() else null

        val mapsLink = location?.let { "https://maps.google.com/?q=${it.latitude},${it.longitude}" }
        val message = buildString {
            append("SOS from $name via SafeCircle: ${type.label}. I may be in danger.")
            if (extra != null) append(" ").append(extra)
            append(if (mapsLink != null) " My location: $mapsLink" else " Location unavailable.")
        }

        val phones = withTimeoutOrNull(4_000) {
            runCatching { contacts.getContacts(user.uid) }.getOrNull()
        }.orEmpty().map { it.phone }
        val sent = sendSms(phones, message)

        val groupIds = withTimeoutOrNull(4_000) {
            runCatching { groups.myGroupIds(user.uid) }.getOrNull()
        }.orEmpty()
        alerts.create(groupIds, user.uid, name, type, confidence, location?.latitude, location?.longitude)
        if (location != null) locations.publish(user.uid, name, groupIds, location, sos = true, until = LocationSharing.FOREVER)
        else locations.setSosFlag(user.uid, groupIds, true)

        // Keep the location live (whatever the timer says) until the user taps "I'm safe".
        // Guardian mode does the live sharing, so turn it on if it was off.
        sharing.setSos(true)
        if (!GuardianService.running.value && hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            runCatching { GuardianService.start(context) }
        }

        return SosResult(smsSent = sent, circlesNotified = groupIds.size, hasLocation = location != null)
    }

    /** Clears the SOS flag on the map and tells the circle the user is safe. */
    suspend fun markSafe() {
        val user = auth.currentUser ?: return
        val groupIds = withTimeoutOrNull(4_000) { runCatching { groups.myGroupIds(user.uid) }.getOrNull() }.orEmpty()
        sharing.setSos(false) // back to the normal timer; if it already ran out, sharing stops now
        locations.setSosFlag(user.uid, groupIds, false)
        alerts.create(groupIds, user.uid, auth.displayName, AlertType.SAFE, 1f, null, null)
    }

    /** Opens the dialer and places a call to the first emergency contact (UI only). */
    suspend fun callFirstContact(): Boolean {
        val uid = auth.currentUser?.uid ?: return false
        val phone = withTimeoutOrNull(3_000) { runCatching { contacts.getContacts(uid) }.getOrNull() }
            ?.firstOrNull()?.phone ?: return false
        val action = if (hasPermission(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        context.startActivity(Intent(action, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    private fun sendSms(phones: List<String>, message: String): Int {
        if (phones.isEmpty() || !hasPermission(Manifest.permission.SEND_SMS)) return 0
        val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        } ?: return 0
        val parts = sms.divideMessage(message)
        return phones.count { phone ->
            runCatching { sms.sendMultipartTextMessage(phone, null, parts, null, null) }.isSuccess
        }
    }

    private fun hasPermission(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
}
