package com.safecircle.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.safecircle.app.ui.AppRoot
import com.safecircle.app.ui.appContainer
import com.safecircle.app.service.GuardianService
import com.safecircle.app.ui.home.StopGuardianDialog
import com.safecircle.app.ui.home.StopSharingDialog
import com.safecircle.app.ui.groups.InviteLink
import com.safecircle.app.ui.theme.SafeCircleTheme

class MainActivity : ComponentActivity() {

    /** Join code from an invite link, waiting to be shown (survives the sign-in screen). */
    private var pendingInviteCode by mutableStateOf<String?>(null)

    /** The Guardian notification's "Stop sharing" was tapped: ask before stopping. */
    private var confirmStopSharing by mutableStateOf(false)

    /** The Guardian notification's "Stop guardian" was tapped: ask before turning it off. */
    private var confirmStopGuardian by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Don't re-handle the same link after a screen rotation.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            SafeCircleTheme {
                AppRoot(
                    inviteCode = pendingInviteCode,
                    onInviteHandled = { pendingInviteCode = null },
                )
                if (confirmStopSharing) {
                    val c = appContainer()
                    StopSharingDialog(
                        onStop = {
                            // An SOS or a journey may have started while the dialog was open:
                            // sharing can't be stopped then (same rule as the notification buttons).
                            if (!c.sharing.sos.value && c.journeys.active.value == null) c.sharing.stop()
                            confirmStopSharing = false
                        },
                        onKeep = { confirmStopSharing = false },
                    )
                }
                if (confirmStopGuardian) {
                    val c = appContainer()
                    val journey by c.journeys.active.collectAsState()
                    StopGuardianDialog(
                        journeyTo = journey?.destName,
                        onStop = { GuardianService.stop(this); confirmStopGuardian = false },
                        onKeep = { confirmStopGuardian = false },
                    )
                }
            }
        }
    }

    // launchMode="singleTop": a link tapped while the app is open arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == ACTION_CONFIRM_STOP_SHARING) { confirmStopSharing = true; return }
        if (intent?.action == ACTION_CONFIRM_STOP_GUARDIAN) { confirmStopGuardian = true; return }
        if (intent?.action != Intent.ACTION_VIEW) return
        InviteLink.codeFrom(intent.data?.path)?.let { pendingInviteCode = it }
    }

    companion object {
        const val ACTION_CONFIRM_STOP_SHARING = "com.safecircle.app.CONFIRM_STOP_SHARING"
        const val ACTION_CONFIRM_STOP_GUARDIAN = "com.safecircle.app.CONFIRM_STOP_GUARDIAN"
    }
}
