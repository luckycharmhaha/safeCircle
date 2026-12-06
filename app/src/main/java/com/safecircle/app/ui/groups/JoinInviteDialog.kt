package com.safecircle.app.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.safecircle.app.data.model.Group
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.launch

private sealed interface InviteState {
    data object Loading : InviteState
    data class Found(val group: Group, val alreadyMember: Boolean) : InviteState
    data object Joining : InviteState
    data class Failed(val message: String) : InviteState
}

/**
 * Shown when the app is opened from an invite link. Looks the circle up first, so the user
 * sees its name before joining. [onJoined] runs after a successful join (e.g. go to Circles).
 */
@Composable
fun JoinInviteDialog(code: String, onDismiss: () -> Unit, onJoined: () -> Unit) {
    val c = appContainer()
    val uid = c.auth.currentUser?.uid.orEmpty()
    val scope = rememberCoroutineScope()
    var state by remember(code) { mutableStateOf<InviteState>(InviteState.Loading) }

    LaunchedEffect(code) {
        state = runCatching { c.groups.findByCode(code) }.fold(
            onSuccess = { g ->
                if (g == null) InviteState.Failed("No circle found with code $code. It may have been deleted.")
                else InviteState.Found(g, alreadyMember = uid in g.memberIds)
            },
            onFailure = { InviteState.Failed(it.message ?: "Couldn't look up the circle. Check your internet.") },
        )
    }

    val current = state
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (current) {
                    is InviteState.Found -> if (current.alreadyMember) "Already in \"${current.group.name}\"" else "Join \"${current.group.name}\"?"
                    is InviteState.Failed -> "Couldn't open invite"
                    else -> "Circle invite"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (current) {
                    InviteState.Loading, InviteState.Joining -> CircularProgressIndicator()
                    is InviteState.Found -> Text(
                        if (current.alreadyMember) "You're already a member of this circle."
                        else "Its ${current.group.memberIds.size} member(s) will see your live location while guardian mode is on, " +
                            "and get your SOS alerts. You'll see theirs too."
                    )
                    is InviteState.Failed -> Text(current.message)
                }
            }
        },
        confirmButton = {
            if (current is InviteState.Found && !current.alreadyMember) {
                Button(onClick = {
                    state = InviteState.Joining
                    scope.launch {
                        runCatching { c.groups.joinGroup(uid, code) }
                            .onSuccess { onJoined() }
                            .onFailure { state = InviteState.Failed(it.message ?: "Couldn't join the circle.") }
                    }
                }) { Text("Join") }
            } else {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = {
            if (current is InviteState.Found && !current.alreadyMember) TextButton(onClick = onDismiss) { Text("Not now") }
        },
    )
}
