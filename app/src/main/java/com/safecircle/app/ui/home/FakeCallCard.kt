package com.safecircle.app.ui.home

import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.safecircle.app.data.FakeCallers
import com.safecircle.app.service.FakeCallService
import com.safecircle.app.service.FakeCallTileService
import com.safecircle.app.ui.appContainer
import com.safecircle.app.ui.fakecall.CallVoice
import com.safecircle.app.ui.theme.SosRed

/** Safety screen card: pick who calls and when, test it, and add the Quick Settings tile. */
@Composable
fun FakeCallCard() {
    val context = LocalContext.current
    val settings = appContainer().fakeCalls
    val caller by settings.caller.collectAsState()
    val delaySeconds by settings.delaySeconds.collectAsState()
    val phase by FakeCallService.phase.collectAsState()

    // Re-checked whenever the user comes back from the system settings page.
    var fullScreenAllowed by remember { mutableStateOf(true) }
    var tileMessage by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<CallVoice?>(null) }
    DisposableEffect(Unit) { onDispose { preview?.release() } }
    LifecycleResumeEffect(Unit) {
        fullScreenAllowed = canShowFullScreen(context)
        onPauseOrDispose {}
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Fake call", style = MaterialTheme.typography.titleMedium)
            Text(
                "A pretend incoming call to get you out of an uncomfortable situation. Answer it and the caller " +
                    "talks to you through the earpiece.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("Who calls", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FakeCallers.all.forEach { c ->
                    FilterChip(selected = c.id == caller.id, onClick = { settings.setCaller(c.id) }, label = { Text(c.name) })
                }
            }
            TextButton(onClick = {
                preview?.release()
                preview = CallVoice(context, caller, preview = true).also { it.startPreview() }
            }) { Text("Hear ${caller.name}'s voice") }
            Text("When", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FakeCallers.DELAYS_SECONDS.forEach { s ->
                    FilterChip(selected = s == delaySeconds, onClick = { settings.setDelay(s) }, label = { Text(FakeCallers.delayLabel(s)) })
                }
            }
            if (!fullScreenAllowed) {
                Text(
                    "Allow full-screen notifications so the call can ring over the lock screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SosRed,
                )
                TextButton(onClick = { openFullScreenSettings(context) }) { Text("Allow") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (phase is FakeCallService.Phase.Waiting) {
                    OutlinedButton(onClick = { FakeCallService.stop(context) }) { Text("Cancel call") }
                } else {
                    Button(
                        onClick = { FakeCallService.start(context, caller.id, delaySeconds) },
                        enabled = phase == FakeCallService.Phase.Idle,
                    ) {
                        Text(if (delaySeconds == 0) "Call me now" else "Call me ${FakeCallers.delayLabel(delaySeconds).lowercase()}")
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    OutlinedButton(onClick = { addTile(context) { tileMessage = it } }) { Text("Add to Quick Settings") }
                }
            }
            Text(
                tileMessage ?: "Quick Settings: swipe down twice, tap the pencil (Edit) and drag the \"Fake call\" tile in.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun canShowFullScreen(context: Context): Boolean =
    Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

private fun openFullScreenSettings(context: Context) {
    if (Build.VERSION.SDK_INT < 34) return
    context.startActivity(
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
    )
}

/**
 * Android 13+: the system asks "Add Fake call tile to Quick Settings?". Some phones (seen on Samsung)
 * skip the question, so [onResult] gets a message saying what happened or how to add it by hand.
 */
private fun addTile(context: Context, onResult: (String) -> Unit) {
    if (Build.VERSION.SDK_INT < 33) return
    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, FakeCallTileService::class.java),
        "Fake call",
        Icon.createWithResource(context, android.R.drawable.ic_menu_call),
        context.mainExecutor,
    ) { result ->
        Log.d("FakeCall", "Add tile result: $result")
        onResult(
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Added. Swipe down to find the \"Fake call\" tile."
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "The \"Fake call\" tile is already in Quick Settings. Swipe down twice and look through the tile pages, or tap the pencil (Edit) to move it to the top."
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Not added. You can still add it by hand: swipe down twice, tap the pencil (Edit) and drag \"Fake call\" in."
                else -> "Your phone didn't add it automatically. Swipe down twice, tap the pencil (Edit) and drag \"Fake call\" in."
            }
        )
    }
}
