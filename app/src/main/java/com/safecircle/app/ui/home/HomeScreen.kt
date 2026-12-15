package com.safecircle.app.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.safecircle.app.AppContainer
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.model.Alert
import com.safecircle.app.data.model.AlertType
import com.safecircle.app.service.GuardianService
import com.safecircle.app.service.Notifications
import com.safecircle.app.ui.appContainer
import com.safecircle.app.ui.theme.SafeGreen
import com.safecircle.app.ui.theme.SosRed
import com.safecircle.app.ui.theme.WarnOrange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val c: AppContainer) : ViewModel() {

    /** null = idle, 3..1 = counting down before the SOS fires. */
    var countdown by mutableStateOf<Int?>(null)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    private var countdownJob: Job? = null

    /** null = still loading, so the "no contact" warning doesn't flash on start-up. */
    val contactCount: StateFlow<Int?> = (c.auth.currentUser?.uid?.let { uid -> c.contacts.contacts(uid).map<List<*>, Int?> { it.size } }
        ?: emptyFlow())
        .catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun showStatus(text: String) { status = text }

    val alerts: StateFlow<List<Alert>> = (c.auth.currentUser?.uid?.let { uid ->
        c.groups.myGroups(uid).map { g -> g.map { it.id } }.flatMapLatest { c.alerts.alertsForGroups(it) }
    } ?: emptyFlow())
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Tap once to start a 3 s countdown, tap again to cancel (prevents pocket-presses). */
    fun onSosPressed() {
        if (countdownJob?.isActive == true) {
            countdownJob?.cancel(); countdown = null; status = "SOS cancelled"
            return
        }
        countdownJob = viewModelScope.launch {
            for (s in 3 downTo 1) { countdown = s; delay(1_000) }
            countdown = null
            status = "Sending SOS…"
            val r = c.sos.trigger(AlertType.MANUAL)
            status = "SOS sent: SMS to ${r.smsSent} contact(s), ${r.circlesNotified} circle(s) alerted" +
                if (!r.hasLocation) " (location unavailable)" else ""
        }
    }

    fun markSafe() = viewModelScope.launch { c.sos.markSafe(); status = "Your circles were told you're safe" }

    fun callContact() = viewModelScope.launch {
        if (!c.sos.callFirstContact()) status = "Add an emergency contact first"
    }

    fun signOut() = c.auth.signOut()
}

private fun requiredPermissions(withMic: Boolean) = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    add(Manifest.permission.SEND_SMS)
    add(Manifest.permission.CALL_PHONE)
    if (withMic) add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenContacts: () -> Unit = {}) {
    val c = appContainer()
    val context = LocalContext.current
    val vm: HomeViewModel = viewModel { HomeViewModel(c) }
    val guardianOn by GuardianService.running.collectAsState()
    val screamOn by c.settings.screamDetection.collectAsState()
    val motionOn by c.settings.motionDetection.collectAsState()
    val testMode by c.settings.testMode.collectAsState()
    val alerts by vm.alerts.collectAsState()
    val contactCount by vm.contactCount.collectAsState()
    val noContacts = contactCount == 0

    var startAfterGrant by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val locationOk = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (startAfterGrant) {
            if (locationOk) GuardianService.start(context) else c.sharing.stop()
        }
        startAfterGrant = false
    }
    LaunchedEffect(Unit) { permissionLauncher.launch(requiredPermissions(screamOn).toTypedArray()) }

    val sharingUntil by c.sharing.until.collectAsState()
    val sosActive by c.sharing.sos.collectAsState()
    val journey by c.journeys.active.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Keyed on the timer: when it starts or changes, read the clock right away. With a stale `now`
    // (up to 15 s old) a fresh 15 min timer showed as "16 min left" until the next tick.
    LaunchedEffect(sharingUntil, sosActive) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }

    // "Share location for…" dialog: used when turning Guardian on, and for "Share again".
    var askDuration by remember { mutableStateOf(false) }
    if (askDuration) {
        ShareDurationDialog(
            onConfirm = { minutes ->
                askDuration = false
                c.sharing.start(minutes)
                if (!guardianOn) {
                    startAfterGrant = true
                    permissionLauncher.launch(requiredPermissions(screamOn).toTypedArray())
                }
            },
            onDismiss = { askDuration = false },
        )
    }

    // "Stop sharing" asks first, here and in the Guardian notification: it sits next to "+30 min".
    var askStop by remember { mutableStateOf(false) }
    if (askStop) {
        StopSharingDialog(
            onStop = { askStop = false; c.sharing.stop() },
            onKeep = { askStop = false },
        )
    }

    // Turning Guardian off asks first too: it also stops detection, sharing and any journey.
    var askStopGuardian by remember { mutableStateOf(false) }
    if (askStopGuardian) {
        StopGuardianDialog(
            journeyTo = journey?.destName,
            onStop = { askStopGuardian = false; GuardianService.stop(context) },
            onKeep = { askStopGuardian = false },
        )
    }

    fun restartGuardianIfRunning() {
        if (guardianOn) { GuardianService.stop(context); GuardianService.start(context) }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Hi, ${c.auth.displayName}") },
            actions = {
                IconButton(onClick = { GuardianService.stop(context); vm.signOut() }) {
                    Icon(Icons.AutoMirrored.Filled.Logout, "Sign out")
                }
            },
        )
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    Button(
                        onClick = vm::onSosPressed,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = SosRed),
                        modifier = Modifier.size(190.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(vm.countdown?.toString() ?: "SOS", fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(if (vm.countdown != null) "tap to cancel" else "tap for help", color = Color.White)
                        }
                    }
                }
            }
            if (noContacts) {
                item {
                    Card(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenContacts),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = SosRed)
                            Spacer(Modifier.size(12.dp))
                            Column {
                                Text("No emergency contact", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Nobody will get an SMS if you need help. Tap to add one. Guardian mode needs at least one.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
            item {
                vm.status?.let { Text(it, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.callContact() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Call, null); Spacer(Modifier.size(6.dp)); Text("Call contact")
                    }
                    OutlinedButton(onClick = { vm.markSafe() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.CheckCircle, null, tint = SafeGreen); Spacer(Modifier.size(6.dp)); Text("I'm safe")
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        SettingRow(
                            title = "Guardian mode",
                            subtitle = "Share live location with your circles and run AI danger detection in the background",
                            checked = guardianOn,
                        ) { on ->
                            if (on && noContacts) {
                                vm.showStatus("Add an emergency contact first: guardian mode needs someone to send the SMS to.")
                                onOpenContacts()
                            } else if (on) {
                                askDuration = true
                            } else askStopGuardian = true
                        }
                        if (guardianOn) {
                            SharingStatus(
                                until = sharingUntil, sos = sosActive, journeyTo = journey?.destName, now = now,
                                onExtend = { c.sharing.extend() },
                                onStop = { askStop = true },
                                onShareAgain = { askDuration = true },
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        SettingRow(
                            title = "AI scream detection",
                            subtitle = "Our own on-device scream model (built on Google's YAMNet) listens for screams and breaking glass. Audio never leaves your phone.",
                            checked = screamOn,
                        ) { c.settings.setScreamDetection(it); restartGuardianIfRunning() }
                        SettingRow(
                            title = "Fall & struggle detection",
                            subtitle = "Motion sensors detect a hard fall or the phone being violently shaken or snatched.",
                            checked = motionOn,
                        ) { c.settings.setMotionDetection(it); restartGuardianIfRunning() }
                        SettingRow(
                            title = "Test mode",
                            subtitle = if (testMode) "ON: automatic alerts are only shown on this phone. No SMS, no circle alert. (The SOS button is always real.)"
                                else "OFF: automatic alerts send real SMS and circle alerts.",
                            checked = testMode,
                        ) { c.settings.setTestMode(it) }
                        Text(
                            "Automatic alerts give you 10 seconds to cancel before anything is sent.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
            item { FakeCallCard() }
            item { Text("Recent alerts in your circles", style = MaterialTheme.typography.titleMedium) }
            if (alerts.isEmpty()) {
                item { Text("No alerts yet.", style = MaterialTheme.typography.bodyMedium) }
            }
            items(alerts, key = { it.groupId + it.id }) { alert -> AlertRow(alert) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Pick how long to share live location. 1 hour is selected unless the user picks something else. */
@Composable
private fun ShareDurationDialog(onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableIntStateOf(LocationSharing.DEFAULT_MINUTES) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share live location for") },
        text = {
            Column {
                Text(
                    "Your circles see you on the map for this long. An SOS always keeps sharing until you tap \"I'm safe\".",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                LocationSharing.DURATIONS.forEach { minutes ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = chosen == minutes, onClick = { chosen = minutes }, role = Role.RadioButton)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = chosen == minutes, onClick = null)
                        Text(
                            LocationSharing.label(minutes) + if (minutes == LocationSharing.DEFAULT_MINUTES) " (default)" else "",
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(chosen) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Under the Guardian switch: is my location being shared, and for how long? */
@Composable
private fun SharingStatus(
    until: Long?, sos: Boolean, journeyTo: String?, now: Long,
    onExtend: () -> Unit, onStop: () -> Unit, onShareAgain: () -> Unit,
) {
    val context = LocalContext.current
    val sharing = LocationSharing.isSharing(until, sos, now)
    val text = when {
        sos -> "SOS: sharing your location until you tap \"I'm safe\""
        journeyTo != null -> "On a journey to $journeyTo: sharing until you arrive. Manage it on the Map."
        until == LocationSharing.FOREVER -> "Sharing your location until you stop it"
        until != null && until > now -> {
            val endsAt = DateUtils.formatDateTime(context, until, DateUtils.FORMAT_SHOW_TIME)
            "Sharing your location · ${LocationSharing.remainingText(until, now)} (until $endsAt)"
        }
        else -> "Not sharing your location. Danger detection is still on."
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LocationOn, null, tint = if (sos) SosRed else if (sharing) MaterialTheme.colorScheme.primary else Color.Gray)
            Spacer(Modifier.size(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                sos -> Unit // the SOS override can only be ended with "I'm safe"
                journeyTo != null -> Unit // ends on arrival, or with "End journey" on the Map
                sharing -> {
                    if (until != LocationSharing.FOREVER) OutlinedButton(onClick = onExtend) { Text("+30 min") }
                    TextButton(onClick = onStop) { Text("Stop sharing") }
                }
                else -> Button(onClick = onShareAgain) { Text("Share location") }
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AlertRow(alert: Alert) {
    val context = LocalContext.current
    val safe = alert.alertType.isGoodNews
    val warning = alert.alertType.isWarning
    val time = alert.createdAt?.toDate()?.time?.let { DateUtils.getRelativeTimeSpanString(it).toString() } ?: ""
    ListItem(
        leadingContent = {
            Icon(
                if (safe) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                tint = when {
                    safe -> SafeGreen
                    warning -> WarnOrange
                    else -> SosRed
                },
            )
        },
        headlineContent = {
            Text(
                if (safe || warning) Notifications.alertTitle(alert)
                else "${alert.name}: ${alert.alertType.label}"
            )
        },
        supportingContent = {
            // Only the scream detector produces a real model score; motion alerts come from
            // rule-based thresholds, so we say what was detected instead of showing a fake number.
            val detail = when (alert.alertType) {
                AlertType.SCREAM -> " · AI confidence ${(alert.confidence * 100).toInt()}%"
                AlertType.FALL -> " · fall detected by motion sensors"
                AlertType.STRUGGLE -> " · violent shaking detected by motion sensors"
                else -> ""
            }
            Text(time + detail)
        },
        modifier = Modifier.clickable(enabled = alert.lat != null) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${alert.lat},${alert.lng}?q=${alert.lat},${alert.lng}")))
        },
    )
}
