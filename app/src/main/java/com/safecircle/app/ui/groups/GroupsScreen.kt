package com.safecircle.app.ui.groups

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.safecircle.app.AppContainer
import com.safecircle.app.data.model.Group
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class GroupsViewModel(private val c: AppContainer) : ViewModel() {
    private val uid = c.auth.currentUser?.uid.orEmpty()

    val groups: StateFlow<List<Group>> = (if (uid.isNotEmpty()) c.groups.myGroups(uid) else emptyFlow())
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var newName by mutableStateOf("")
    var joinCode by mutableStateOf("")
    var message by mutableStateOf<String?>(null)
        private set

    fun create() {
        if (newName.isBlank()) { message = "Give your circle a name"; return }
        viewModelScope.launch {
            runCatching { c.groups.createGroup(uid, newName) }
                .onSuccess { message = "Created \"${it.name}\". Share code ${it.code}"; newName = "" }
                .onFailure { message = it.message }
        }
    }

    fun join() {
        if (joinCode.trim().length != 6) { message = "Codes are 6 characters"; return }
        viewModelScope.launch {
            runCatching { c.groups.joinGroup(uid, joinCode) }
                .onSuccess { message = "Joined \"${it.name}\""; joinCode = "" }
                .onFailure { message = it.message }
        }
    }

    fun leave(group: Group) = viewModelScope.launch {
        runCatching { c.groups.leaveGroup(uid, group.id) }.onFailure { message = it.message }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(onOpenMap: (String) -> Unit) {
    val c = appContainer()
    val vm: GroupsViewModel = viewModel { GroupsViewModel(c) }
    val groups by vm.groups.collectAsState()
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("My circles") })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Create a circle", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(vm.newName, { vm.newName = it }, label = { Text("e.g. Family") }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(onClick = vm::create, modifier = Modifier.padding(start = 8.dp)) { Text("Create") }
                        }
                        Text("Join with a code", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(vm.joinCode, { vm.joinCode = it.uppercase().take(6) }, label = { Text("6-character code") }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(onClick = vm::join, modifier = Modifier.padding(start = 8.dp)) { Text("Join") }
                        }
                        vm.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            if (groups.isEmpty()) item { Text("You're not in any circle yet. Create one and share the code with family or friends.") }
            items(groups, key = { it.id }) { g ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.name, style = MaterialTheme.typography.titleMedium)
                            Text("Code: ${g.code}", fontFamily = FontFamily.Monospace)
                            Text("${g.memberIds.size} member(s)", style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { onOpenMap(g.id) }) { Icon(Icons.Filled.Map, "Open map") }
                        IconButton(onClick = {
                            val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, "Join my SafeCircle \"${g.name}\" with code ${g.code}")
                            context.startActivity(Intent.createChooser(share, "Share code"))
                        }) { Icon(Icons.Filled.Share, "Share code") }
                        IconButton(onClick = { vm.leave(g) }) { Icon(Icons.AutoMirrored.Filled.ExitToApp, "Leave") }
                    }
                }
            }
        }
    }
}
