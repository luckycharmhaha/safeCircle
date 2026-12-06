package com.safecircle.app.ui.contacts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.safecircle.app.AppContainer
import com.safecircle.app.data.model.Contact
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ContactsViewModel(private val c: AppContainer) : ViewModel() {
    private val uid = c.auth.currentUser?.uid.orEmpty()

    val contacts: StateFlow<List<Contact>> = (if (uid.isNotEmpty()) c.contacts.contacts(uid) else emptyFlow())
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var name by mutableStateOf("")
    var phone by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
        private set

    fun add() {
        val digits = phone.filter { it.isDigit() || it == '+' }
        error = when {
            name.isBlank() -> "Enter a name"
            digits.count { it.isDigit() } < 10 -> "Enter a valid phone number (with country code, e.g. +91...)"
            else -> null
        }
        if (error != null) return
        viewModelScope.launch {
            runCatching { c.contacts.add(uid, name, digits) }
                .onSuccess { name = ""; phone = "" }
                .onFailure { error = it.message }
        }
    }

    /** The last contact can't be deleted: an SOS with nobody to text is pointless. */
    fun delete(contact: Contact) {
        if (contacts.value.size <= 1) {
            error = "You need at least one emergency contact. Add another one before deleting ${contact.name}."
            return
        }
        error = null
        viewModelScope.launch { runCatching { c.contacts.delete(uid, contact.id) }.onFailure { error = it.message } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen() {
    val c = appContainer()
    val vm: ContactsViewModel = viewModel { ContactsViewModel(c) }
    val contacts by vm.contacts.collectAsState()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Emergency contacts") })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    "These people get an SMS with your location when you send an SOS. SMS works even without mobile data. " +
                        "You need at least one.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(vm.name, { vm.name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            vm.phone, { vm.phone = it }, label = { Text("Phone (+91…)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
                        )
                        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(onClick = vm::add, modifier = Modifier.fillMaxWidth()) { Text("Add contact") }
                    }
                }
            }
            items(contacts, key = { it.id }) { contact ->
                ListItem(
                    leadingContent = { Icon(Icons.Filled.Person, null) },
                    headlineContent = { Text(contact.name) },
                    supportingContent = { Text(contact.phone) },
                    trailingContent = { IconButton(onClick = { vm.delete(contact) }) { Icon(Icons.Filled.Delete, "Delete") } },
                )
            }
        }
    }
}
