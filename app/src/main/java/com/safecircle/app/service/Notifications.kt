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
import com.safecircle.app.MainActivity
import com.safecircle.app.data.model.Alert
import com.safecircle.app.data.model.AlertType

object Notifications {
    const val CHANNEL_GUARDIAN = "guardian"
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_SHARING = "sharing"

    const val ID_GUARDIAN = 1
    const val ID_COUNTDOWN = 2
    const val ID_SOS_SENT = 3
    const val ID_SHARING = 4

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
                    addAction(0, "Stop sharing", servicePending(context, GuardianService.ACTION_STOP_SHARING, 13))
                }
            }
            .addAction(0, "Stop guardian", servicePending(context, GuardianService.ACTION_STOP, 10))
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
            .setContentTitle(
                if (alert.alertType == AlertType.SAFE) "${alert.name} is safe"
                else "${alert.name} needs help!"
            )
            .setContentText(alert.alertType.label + if (alert.lat != null) ". Tap to see location." else "")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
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

    private fun servicePending(context: Context, action: String, requestCode: Int) = PendingIntent.getService(
        context, requestCode,
        Intent(context, GuardianService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE,
    )
}
