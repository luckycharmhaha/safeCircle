package com.safecircle.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.safecircle.app.ui.AppRoot
import com.safecircle.app.ui.groups.InviteLink
import com.safecircle.app.ui.theme.SafeCircleTheme

class MainActivity : ComponentActivity() {

    /** Join code from an invite link, waiting to be shown (survives the sign-in screen). */
    private var pendingInviteCode by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Don't re-handle the same link after a screen rotation.
        if (savedInstanceState == null) handleInvite(intent)
        setContent {
            SafeCircleTheme {
                AppRoot(
                    inviteCode = pendingInviteCode,
                    onInviteHandled = { pendingInviteCode = null },
                )
            }
        }
    }

    // launchMode="singleTop": a link tapped while the app is open arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleInvite(intent)
    }

    private fun handleInvite(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        InviteLink.codeFrom(intent.data?.path)?.let { pendingInviteCode = it }
    }
}
