package com.safecircle.app.ui.home

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.safecircle.app.ui.theme.SosRed

/**
 * "Turn off guardian mode?" shown before Guardian stops, from the notification's Stop guardian
 * button (easy to hit by accident under the Quick Settings tiles) and from the switch on Home.
 * [journeyTo]: the destination of a journey that turning off would cancel, if any.
 */
@Composable
fun StopGuardianDialog(journeyTo: String?, onStop: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep, // tapping outside or Back keeps Guardian on: the safe choice
        title = { Text("Turn off guardian mode?") },
        text = {
            val journey = journeyTo?.let { " Your journey to $it will be cancelled." } ?: ""
            Text(
                "Scream and fall detection will stop, and your circles will stop seeing your location.$journey"
            )
        },
        confirmButton = {
            TextButton(onClick = onStop, colors = ButtonDefaults.textButtonColors(contentColor = SosRed)) {
                Text("Turn off")
            }
        },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep on") } },
    )
}
