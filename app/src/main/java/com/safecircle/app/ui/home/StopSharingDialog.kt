package com.safecircle.app.ui.home

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.safecircle.app.ui.theme.SosRed

/**
 * "Stop sharing your location?" shown when the Guardian notification's Stop sharing button is
 * tapped. That button sits right under the Quick Settings tiles, so it is easy to hit by accident.
 */
@Composable
fun StopSharingDialog(onStop: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep, // tapping outside or Back keeps sharing: the safe choice
        title = { Text("Stop sharing your location?") },
        text = {
            Text("Your circles will see a grey \"stopped sharing\" dot where you are now. Guardian mode stays on.")
        },
        confirmButton = {
            TextButton(onClick = onStop, colors = ButtonDefaults.textButtonColors(contentColor = SosRed)) {
                Text("Stop sharing")
            }
        },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep sharing") } },
    )
}
