package com.safecircle.app.ui.fakecall

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.safecircle.app.data.Caller
import com.safecircle.app.data.FakeCallers
import com.safecircle.app.service.FakeCallService

/**
 * The fake call screen: ringing (Answer / Decline), then the call itself (timer, Mute, Speaker, End).
 * Opens over the lock screen and turns the screen on, like a real incoming call. It runs in its own
 * task, so ending the call never reveals SafeCircle's screens behind it.
 */
class FakeCallActivity : ComponentActivity() {

    private lateinit var caller: Caller
    private var answeredAt by mutableStateOf<Long?>(null)
    private var speakerOn by mutableStateOf(false)
    private var muted by mutableStateOf(false)
    private var voice: CallVoice? = null
    private var proximityLock: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        showOverLockScreen()
        caller = FakeCallers.byId(intent.getStringExtra(EXTRA_CALLER))
        if (intent.getBooleanExtra(EXTRA_ANSWERED, false)) answer()

        setContent {
            val phase by FakeCallService.phase.collectAsState()
            val since = answeredAt
            if (since == null) {
                // Declined from the notification, or rang out unanswered: close the ringing screen.
                LaunchedEffect(phase) { if (phase == FakeCallService.Phase.Idle) finishAndRemoveTask() }
                RingingScreen(caller, onAnswer = ::answer, onDecline = ::hangUp)
            } else {
                InCallScreen(
                    caller, since, muted, speakerOn,
                    onMute = { muted = !muted }, // nothing to mute really: your mic isn't used
                    onSpeaker = { speakerOn = !speakerOn; voice?.setSpeaker(speakerOn) },
                    onEnd = ::hangUp,
                )
            }
        }
    }

    // Answer tapped in the notification while this screen was already showing the ringing.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_ANSWERED, false)) answer()
    }

    private fun answer() {
        if (answeredAt != null) return
        answeredAt = System.currentTimeMillis()
        FakeCallService.stop(this) // stops the ringtone
        voice = CallVoice(this, caller).also { it.start() }
        screenOffNearEar()
    }

    private fun hangUp() {
        FakeCallService.stop(this)
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        voice?.release()
        voice = null
        proximityLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Like a real call: the screen goes dark when the phone is held to the ear. */
    private fun screenOffNearEar() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
        proximityLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "SafeCircle:fakeCall")
            .apply { acquire(60 * 60_000L) } // released when the call ends; 1 h cap just in case
    }

    companion object {
        private const val EXTRA_CALLER = "caller"
        private const val EXTRA_ANSWERED = "answered"

        fun pending(context: Context, callerId: String, answered: Boolean, requestCode: Int): PendingIntent =
            PendingIntent.getActivity(
                context, requestCode,
                Intent(context, FakeCallActivity::class.java)
                    .putExtra(EXTRA_CALLER, callerId)
                    .putExtra(EXTRA_ANSWERED, answered)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
