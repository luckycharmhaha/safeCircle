package com.safecircle.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.safecircle.app.data.Caller
import com.safecircle.app.data.FakeCallers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs a fake call up to the moment it is answered: waits the chosen delay (a "Fake call in 30 s"
 * notification with Cancel), then rings like a real call: ringtone, vibration and an incoming-call
 * notification that opens [com.safecircle.app.ui.fakecall.FakeCallActivity] full screen.
 * Once answered or declined (or after 30 s unanswered) the service stops; the call screen does the rest.
 *
 * It is a "short service" (Android 14+): allowed to run about 3 minutes, which is plenty here.
 */
class FakeCallService : Service() {

    sealed interface Phase {
        data object Idle : Phase
        data class Waiting(val caller: Caller, val ringsAt: Long) : Phase
        data class Ringing(val caller: Caller) : Phase
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var ringtone: Ringtone? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(
                FakeCallers.byId(intent.getStringExtra(EXTRA_CALLER)),
                intent.getIntExtra(EXTRA_DELAY, 0),
            )
            // Cancel (while waiting), Decline, or the call screen saying "answered": all end the service.
            else -> finish()
        }
        return START_NOT_STICKY
    }

    private fun start(caller: Caller, delaySeconds: Int) {
        if (_phase.value != Phase.Idle) {
            // Already waiting or ringing: a second tap must not stack up a second call.
            Log.d(TAG, "Fake call already in progress, ignoring start")
            return
        }
        if (delaySeconds > 0) {
            val ringsAt = System.currentTimeMillis() + delaySeconds * 1000L
            _phase.value = Phase.Waiting(caller, ringsAt)
            foreground(Notifications.fakeCallWaiting(this, caller, ringsAt))
        } else {
            // Must call startForeground within a few seconds of being started.
            foreground(Notifications.fakeCallIncoming(this, caller))
        }
        job = scope.launch {
            delay(delaySeconds * 1000L)
            ring(caller)
            delay(FakeCallers.RING_TIMEOUT_MS)
            finish() // nobody answered: a missed call
        }
    }

    private fun ring(caller: Caller) {
        _phase.value = Phase.Ringing(caller)
        // Same id as the foreground notification: replaces "Fake call in 30 s" with the call itself.
        foreground(Notifications.fakeCallIncoming(this, caller))
        startRinging()
    }

    private fun foreground(notification: android.app.Notification) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, Notifications.ID_FAKE_CALL, notification, type)
    }

    /** Ring and vibrate like a real call, following the phone's sound mode (silent stays silent). */
    private fun startRinging() {
        val audio = getSystemService(AudioManager::class.java)
        val mode = audio.ringerMode
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }
        if (mode != AudioManager.RINGER_MODE_SILENT) {
            vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0)) // repeat from index 0
        }
    }

    private fun stopRinging() {
        ringtone?.stop()
        ringtone = null
        vibrator().cancel()
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)

    private fun finish() {
        job?.cancel()
        stopRinging()
        _phase.value = Phase.Idle
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 14+: a short service ran out of time. Never expected (max 60 s wait + 30 s ring). */
    override fun onTimeout(startId: Int) = finish()

    override fun onDestroy() {
        stopRinging()
        _phase.value = Phase.Idle
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FakeCall"
        private const val ACTION_START = "com.safecircle.app.FAKE_CALL_START"
        const val ACTION_STOP = "com.safecircle.app.FAKE_CALL_STOP"
        private const val EXTRA_CALLER = "caller"
        private const val EXTRA_DELAY = "delay"

        private val _phase = MutableStateFlow<Phase>(Phase.Idle)
        val phase: StateFlow<Phase> = _phase.asStateFlow()

        /** Returns false if Android refused to start it (e.g. from the background). */
        fun start(context: Context, callerId: String, delaySeconds: Int): Boolean = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FakeCallService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_CALLER, callerId)
                    .putExtra(EXTRA_DELAY, delaySeconds),
            )
            true
        } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException is one
            Log.w(TAG, "Couldn't start fake call", e)
            false
        }

        /** Cancel / decline / answered: stops the ringing and the service. */
        fun stop(context: Context) {
            if (_phase.value == Phase.Idle) return
            context.startService(Intent(context, FakeCallService::class.java).setAction(ACTION_STOP))
        }
    }
}
