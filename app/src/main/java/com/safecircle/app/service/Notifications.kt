package com.safecircle.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.app.Person
import com.safecircle.app.MainActivity
import com.safecircle.app.data.Caller
import com.safecircle.app.ui.fakecall.FakeCallActivity
import com.safecircle.app.data.model.Alert
import com.safecircle.app.data.model.AlertType

object Notifications {
    const val CHANNEL_GUARDIAN = "guardian"
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_SHARING = "sharing"
    const val CHANNEL_BATTERY = "battery"
    const val CHANNEL_FAKE_CALL = "fake_call"
    const val CHANNEL_FAKE_CALL_TIMER = "fake_call_timer"

    const val ID_GUARDIAN = 1
    const val ID_COUNTDOWN = 2
    const val ID_SOS_SENT = 3
    const val ID_SHARING = 4
    const val ID_JOURNEY = 5
    const val ID_BATTERY = 6
    const val ID_FAKE_CALL = 7

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_GUARDIAN, "Guardian mode", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown while SafeCircle is protecting you" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SHARING, "Location sharing", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Reminders before your location sharing ends" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_BATTERY, "Low battery", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Your battery is low while SafeCircle is protecting you" }
        )
        nm.createNotificationChannel(
            // The service plays the ringtone itself (so it can stop it on answer): the channel stays silent.
            NotificationChannel(CHANNEL_FAKE_CALL, "Fake calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "The pretend incoming call"
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_FAKE_CALL_TIMER, "Fake call timer", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown while waiting for a fake call to ring" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Emergency alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "SOS alerts from you and your circles"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 500)
            }
        )
    }

    /** The always-visible Guardian notification. [canChangeSharing]: show the +30 min / Stop sharing buttons. */
    fun guardian(context: Context, detail: String, canChangeSharing: Boolean = false) =
        NotificationCompat.Builder(context, CHANNEL_GUARDIAN)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("SafeCircle guardian mode is on")
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .apply {
                if (canChangeSharing) {
                    addAction(0, "+30 min", servicePending(context, GuardianService.ACTION_EXTEND_SHARING, 12))
                    // Opens the app with "Stop sharing?" first: this button sits right under the Quick Settings
                    // tiles, so a stray tap while swiping down must not stop sharing on its own.
                    addAction(0, "Stop sharing", confirmStopSharing(context))
                }
            }
            // Also opens the app with "Turn off guardian mode?" first, for the same reason.
            .addAction(0, "Stop guardian", openAppWith(context, MainActivity.ACTION_CONFIRM_STOP_GUARDIAN, 10))
            .build()

    fun sharingEndsSoon(context: Context, minutesLeft: Int) =
        NotificationCompat.Builder(context, CHANNEL_SHARING)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location sharing ends in $minutesLeft min")
            .setContentText("Still out? Add 30 minutes so your circles can keep seeing you.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .addAction(0, "+30 min", servicePending(context, GuardianService.ACTION_EXTEND_SHARING, 14))
            .build()

    fun sharingEnded(context: Context) =
        NotificationCompat.Builder(context, CHANNEL_SHARING)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location sharing ended")
            .setContentText("Your circles no longer see where you are. Guardian mode is still on.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()

    /** Own phone: battery low. [circleTold]: the circle was just alerted (the 10% warning). */
    fun batteryLow(context: Context, percent: Int, circleTold: Boolean, sharing: Boolean) =
        NotificationCompat.Builder(context, CHANNEL_BATTERY)
            .setSmallIcon(android.R.drawable.ic_lock_idle_low_battery)
            .setContentTitle("Battery $percent%")
            .setContentText(
                when {
                    circleTold -> "Your circle was told your battery is low and can see your last location. Charge soon."
                    sharing -> "Charge soon. Your circle will be told if it drops to 10%."
                    else -> "Charge soon. SafeCircle can't protect you once your phone dies."
                }
            )
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()

    fun countdown(context: Context, type: AlertType, secondsLeft: Int) =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("${type.label}. Sending SOS in $secondsLeft s")
            .setContentText("Tap \"I'm safe\" if this is a false alarm.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(0, "I'm safe, cancel", servicePending(context, GuardianService.ACTION_CANCEL_SOS, 11))
            .build()

    fun sosSent(context: Context, text: String) =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("SOS sent")
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()

    /** Shown in test mode instead of sending: says what would have happened and why. */
    fun testAlert(context: Context, text: String) =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("TEST MODE: nothing was sent")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()

    fun circleAlert(context: Context, alert: Alert) =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(alertTitle(alert))
            .setContentText(
                when {
                    alert.alertType.isWarning -> if (alert.lat != null) "Tap to see their last location." else "Their last location is on the map."
                    else -> alert.alertType.label + if (alert.lat != null) ". Tap to see location." else ""
                }
            )
            .setPriority(
                when {
                    alert.alertType.isGoodNews -> NotificationCompat.PRIORITY_DEFAULT
                    alert.alertType.isWarning -> NotificationCompat.PRIORITY_HIGH
                    else -> NotificationCompat.PRIORITY_MAX
                }
            )
            .setCategory(if (alert.alertType.isGoodNews || alert.alertType.isWarning) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(
                if (alert.lat != null && alert.lng != null) {
                    PendingIntent.getActivity(
                        context, alert.id.hashCode(),
                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:${alert.lat},${alert.lng}?q=${alert.lat},${alert.lng}(${Uri.encode(alert.name)})")),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                } else openApp(context)
            )
            .build()

    /** Headline for an alert from the circle, also used in the app's alert list. */
    fun alertTitle(alert: Alert): String {
        val pct = alert.battery?.let { " ($it%)" } ?: ""
        return when (alert.alertType) {
            AlertType.SAFE -> "${alert.name} is safe"
            AlertType.ARRIVED -> "${alert.name} arrived safely"
            AlertType.LOW_BATTERY -> "${alert.name}'s battery is low$pct"
            AlertType.PHONE_OFF -> "${alert.name}'s phone switched off$pct"
            else -> "${alert.name} needs help!"
        }
    }

    /** Journey: "Are you OK?" Unanswered by the deadline -> circle alert + SMS. */
    fun journeyCheck(context: Context, late: Boolean, destName: String, secondsLeft: Long) =
        NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Are you OK? Alerting your circle in ${secondsLeft / 60}:${"%02d".format(secondsLeft % 60)}")
            .setContentText(
                if (late) "You haven't reached $destName yet." else "You haven't moved for a while on your way to $destName."
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(0, "I'm OK", servicePending(context, GuardianService.ACTION_JOURNEY_OK, 15))
            .build()

    fun journeyArrived(context: Context, destName: String) =
        NotificationCompat.Builder(context, CHANNEL_SHARING)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("You arrived at $destName")
            .setContentText("Your circle was told you arrived safely. Journey ended.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()

    /** On a circle member's phone: someone's journey is overdue and their phone has gone quiet. */
    fun journeyOverdue(context: Context, name: String, destName: String, expectedAt: String, reason: String? = null): android.app.Notification {
        val text = if (reason != null) "Expected by $expectedAt. $reason Try calling them."
            else "Expected by $expectedAt and their phone isn't updating. Try calling them."
        return NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("$name hasn't reached $destName")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
    }

    /** "Call from Mom in 30 s" with Cancel, while the fake call waits to ring. */
    fun fakeCallWaiting(context: Context, caller: Caller, ringsAt: Long) =
        NotificationCompat.Builder(context, CHANNEL_FAKE_CALL_TIMER)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("Call from ${caller.name}")
            .setContentText("Your phone will ring soon")
            .setWhen(ringsAt)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .addAction(0, "Cancel", fakeCallStop(context, 20))
            .build()

    /** Looks and behaves like a normal incoming call: full screen when the phone is locked. */
    fun fakeCallIncoming(context: Context, caller: Caller): android.app.Notification {
        val person = Person.Builder().setName(caller.name).setImportant(true).build()
        return NotificationCompat.Builder(context, CHANNEL_FAKE_CALL)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(caller.name)
            .setContentText("Incoming call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setFullScreenIntent(FakeCallActivity.pending(context, caller.id, answered = false, requestCode = 21), true)
            .setContentIntent(FakeCallActivity.pending(context, caller.id, answered = false, requestCode = 21))
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    person,
                    fakeCallStop(context, 22),
                    FakeCallActivity.pending(context, caller.id, answered = true, requestCode = 23),
                )
            )
            .build()
    }

    private fun fakeCallStop(context: Context, requestCode: Int) =
        servicePendingFor(context, FakeCallService::class.java, FakeCallService.ACTION_STOP, requestCode)

    fun notify(context: Context, id: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun confirmStopSharing(context: Context) =
        openAppWith(context, MainActivity.ACTION_CONFIRM_STOP_SHARING, 13)

    private fun openAppWith(context: Context, action: String, requestCode: Int) = PendingIntent.getActivity(
        context, requestCode,
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun servicePending(context: Context, action: String, requestCode: Int) =
        servicePendingFor(context, GuardianService::class.java, action, requestCode)

    private fun servicePendingFor(context: Context, service: Class<*>, action: String, requestCode: Int) =
        PendingIntent.getService(context, requestCode, Intent(context, service).setAction(action), PendingIntent.FLAG_IMMUTABLE)
}
