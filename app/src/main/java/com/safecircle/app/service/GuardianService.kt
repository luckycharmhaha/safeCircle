package com.safecircle.app.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.firebase.Timestamp
import com.safecircle.app.SafeCircleApp
import com.safecircle.app.data.model.AlertType
import com.safecircle.app.ml.MotionDetector
import com.safecircle.app.ml.MotionEvent
import com.safecircle.app.ml.ScreamDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * "Guardian mode": a foreground service that keeps running with the screen off and
 *  1. shares live location with the user's circles,
 *  2. runs the AI detectors (scream audio + fall/struggle motion),
 *  3. listens for alerts from other circle members and notifies the user.
 *
 * When a detector fires, a 10-second cancellable countdown starts before the SOS is sent.
 * That gives the user a chance to cancel a false alarm.
 */
class GuardianService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val container by lazy { (application as SafeCircleApp).container }

    private var screamDetector: ScreamDetector? = null
    private var motionDetector: MotionDetector? = null
    private var pendingSos: Job? = null
    private var lastSosAt = 0L
    private var started = false
    private val startedAt = Timestamp.now()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_CANCEL_SOS -> { cancelPendingSos(); return START_STICKY }
        }
        if (!started) startGuardian()
        return START_STICKY
    }

    private fun startGuardian() {
        val uid = container.auth.currentUser?.uid
        if (uid == null || !has(Manifest.permission.ACCESS_FINE_LOCATION)) { stopSelf(); return }
        started = true

        val useMic = container.settings.screamDetection.value && has(Manifest.permission.RECORD_AUDIO)
        val useMotion = container.settings.motionDetection.value

        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (useMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val detail = listOfNotNull("Sharing location", "listening for distress".takeIf { useMic }, "motion detection".takeIf { useMotion })
            .joinToString(" · ")
        try {
            ServiceCompat.startForeground(this, Notifications.ID_GUARDIAN, Notifications.guardian(this, detail), type)
        } catch (e: Exception) {
            // Android 12+ refuses location/mic foreground services started from the background
            // (e.g. after a sticky restart). The user simply re-enables guardian mode in the app.
            started = false
            stopSelf()
            return
        }
        _running.value = true

        val name = container.auth.displayName
        val groupIdsFlow = container.groups.myGroups(uid)
            .map { list -> list.map { it.id } }
            .catch { emit(emptyList()) }
            .distinctUntilChanged()

        // 1. Live location → every circle.
        var groupIds = emptyList<String>()
        scope.launch { groupIdsFlow.collect { groupIds = it } }
        scope.launch {
            container.locations.updates().collect { loc -> container.locations.publish(uid, name, groupIds, loc) }
        }

        // 2. AI detectors.
        if (useMic) {
            screamDetector = ScreamDetector(this) { label, score -> onDanger(AlertType.SCREAM, score, label) }
                .also { it.start(scope) }
        }
        if (useMotion) {
            motionDetector = MotionDetector(this) { event ->
                onDanger(if (event == MotionEvent.FALL) AlertType.FALL else AlertType.STRUGGLE, 1f, event.name) // rule-based: no model score
            }.also { it.start() }
        }

        // 3. Alerts from other members of my circles.
        scope.launch { listenForCircleAlerts(uid, groupIdsFlow) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun listenForCircleAlerts(uid: String, groupIds: kotlinx.coroutines.flow.Flow<List<String>>) {
        val seen = HashSet<String>()
        groupIds.flatMapLatest { container.alerts.alertsForGroups(it) }
            .catch { }
            .collect { alerts ->
                alerts.filter { it.uid != uid && it.id !in seen && (it.createdAt ?: startedAt) > startedAt }
                    .forEach { alert ->
                        seen += alert.id
                        Notifications.notify(this, alert.id.hashCode(), Notifications.circleAlert(this, alert))
                    }
            }
    }

    /** Called by a detector. Starts the cancellable countdown unless one is already running. */
    @Synchronized
    private fun onDanger(type: AlertType, confidence: Float, reason: String) {
        if (pendingSos?.isActive == true) return
        if (System.currentTimeMillis() - lastSosAt < SOS_COOLDOWN_MS) return
        pendingSos = scope.launch {
            for (s in COUNTDOWN_SECONDS downTo 1) {
                Notifications.notify(this@GuardianService, Notifications.ID_COUNTDOWN, Notifications.countdown(this@GuardianService, type, s))
                delay(1_000)
            }
            Notifications.cancel(this@GuardianService, Notifications.ID_COUNTDOWN)
            if (container.settings.testMode.value) {
                // No SMS, no circle alert, no cooldown: just report what was detected.
                val score = if (type == AlertType.SCREAM) " (score ${"%.2f".format(confidence)})" else ""
                Notifications.notify(
                    this@GuardianService, Notifications.ID_SOS_SENT,
                    Notifications.testAlert(this@GuardianService, "Would have sent: ${type.label}$score. Detector: $reason."),
                )
                return@launch
            }
            lastSosAt = System.currentTimeMillis()
            val result = container.sos.trigger(type, confidence)
            Notifications.notify(
                this@GuardianService, Notifications.ID_SOS_SENT,
                Notifications.sosSent(this@GuardianService, "SMS to ${result.smsSent} contact(s), ${result.circlesNotified} circle(s) alerted."),
            )
        }
    }

    @Synchronized
    private fun cancelPendingSos() {
        pendingSos?.cancel()
        pendingSos = null
        Notifications.cancel(this, Notifications.ID_COUNTDOWN)
    }

    override fun onDestroy() {
        screamDetector?.stop()
        motionDetector?.stop()
        Notifications.cancel(this, Notifications.ID_COUNTDOWN)
        scope.cancel()
        _running.value = false
        super.onDestroy()
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_STOP = "com.safecircle.app.STOP"
        const val ACTION_CANCEL_SOS = "com.safecircle.app.CANCEL_SOS"
        private const val COUNTDOWN_SECONDS = 10
        private const val SOS_COOLDOWN_MS = 2 * 60_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, GuardianService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, GuardianService::class.java))
    }
}
