package com.safecircle.app.ui.map

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.safecircle.app.data.Journey
import com.safecircle.app.data.JourneyCheck
import com.safecircle.app.data.JourneyProblem
import com.safecircle.app.data.JourneyRules
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.Place
import com.safecircle.app.data.PlaceSearch
import com.safecircle.app.data.SearchResult
import kotlinx.coroutines.launch

/** Where a journey goes, before the user confirms it. [savedId] is set when it's one of their places. */
data class Destination(val name: String, val lat: Double, val lng: Double, val savedId: String? = null)

internal fun formatDistance(m: Double): String =
    if (m < 1_000) "${(m / 10).toInt() * 10} m" else "%.1f km".format(m / 1_000)

internal fun clock(context: Context, ms: Long): String = DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_TIME)

/**
 * Step 1, "Where are you going?": one tap on a saved place, a search by name, or
 * "Choose on the map" (then press and hold on the map).
 */
@Composable
fun DestinationDialog(
    places: List<Place>,
    nearLat: Double?, nearLng: Double?,
    onChosen: (Destination) -> Unit,
    onPickOnMap: () -> Unit,
    onDeletePlace: (Place) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var lastSearchAt by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun search() {
        val now = System.currentTimeMillis()
        // Nominatim's rule: at most one search per second.
        if (query.isBlank() || searching || now - lastSearchAt < 1_000) return
        lastSearchAt = now
        searching = true
        message = null
        focus.clearFocus()
        scope.launch {
            runCatching { PlaceSearch.search(query, nearLat, nearLng) }
                .onSuccess {
                    results = it
                    if (it.isEmpty()) message = "Nothing found. Try another name, or choose on the map."
                }
                .onFailure { message = "Search didn't work. Check your internet, or choose on the map." }
            searching = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Where are you going?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (places.isNotEmpty()) {
                    Text("Your places", style = MaterialTheme.typography.titleSmall)
                    places.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onChosen(Destination(p.name, p.lat, p.lng, p.id)) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.size(8.dp))
                            Text(p.name, Modifier.weight(1f))
                            IconButton(onClick = { onDeletePlace(p) }) { Icon(Icons.Filled.Delete, "Delete ${p.name}") }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search a place") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = { IconButton(onClick = ::search) { Icon(Icons.Filled.Search, "Search") } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                results.forEach { r ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onChosen(Destination(r.name, r.lat, r.lng)) }.padding(vertical = 6.dp)
                    ) {
                        Text(r.name)
                        Text(r.address, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = onPickOnMap, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Choose on the map instead")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Step 2: name, "I'll be there in…" (with a suggestion), save as a place, Start. */
@Composable
fun JourneySetupDialog(
    dest: Destination,
    distanceM: Double?,
    onStart: (name: String, minutes: Int, saveAsPlace: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember(dest) { mutableStateOf(dest.name.ifBlank { "Pinned place" }) }
    val suggested = distanceM?.let { JourneyRules.suggestMinutes(it) }
    var minutes by remember(dest, suggested) { mutableIntStateOf(suggested ?: 30) }
    var save by remember(dest) { mutableStateOf(false) }
    val tooClose = distanceM != null && distanceM < JourneyRules.MIN_TRIP_M

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start journey") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Destination name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                distanceM?.let { Text("${formatDistance(it)} away (straight line)", style = MaterialTheme.typography.bodySmall) }
                if (tooClose) Text("You're already there (less than 300 m away).", color = MaterialTheme.colorScheme.error)
                Text("I'll be there in", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JourneyRules.ARRIVE_OPTIONS.forEach { m ->
                        FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text(LocationSharing.label(m)) })
                    }
                }
                Text(
                    "Expected by ${clock(context, System.currentTimeMillis() + minutes * JourneyRules.MINUTE)}" +
                        if (minutes == suggested) " (suggested from the distance)" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (dest.savedId == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = save, onCheckedChange = { save = it })
                        Text("Save as one of my places")
                    }
                }
                Text(
                    "Your circle sees where you're going. If you're late or don't move for 15 min, you'll be asked " +
                        "\"Are you OK?\". No answer within 2 min alerts your circle and SMSes your emergency contacts.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !tooClose && name.isNotBlank(), onClick = { onStart(name.trim(), minutes, save) }) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** At the bottom of the map while my journey runs. Turns red while "Are you OK?" waits for an answer. */
@Composable
fun JourneyBar(
    journey: Journey, check: JourneyCheck?, distanceLeftM: Double?, now: Long,
    onImOk: () -> Unit, onExtend: () -> Unit, onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = if (check != null) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    else CardDefaults.cardColors()
    Card(modifier.fillMaxWidth(), colors = colors) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("Journey to ${journey.destName}", style = MaterialTheme.typography.titleMedium)
            val late = now > journey.expectedBy
            Text(
                listOfNotNull(
                    "Expected by ${clock(context, journey.expectedBy)}" + if (late) " (late)" else "",
                    distanceLeftM?.let { "${formatDistance(it)} to go" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            if (check != null) {
                val secs = ((check.deadline - now) / 1000).coerceAtLeast(0)
                Text(
                    (if (check.problem == JourneyProblem.LATE) "You're late. " else "You haven't moved for a while. ") +
                        "Are you OK? Your circle will be alerted in about $secs s.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (check != null) Button(onClick = onImOk) { Text("I'm OK") }
                OutlinedButton(onClick = onExtend) { Text("+15 min") }
                TextButton(onClick = onEnd) { Text("End journey") }
            }
        }
    }
}

/** Shown while choosing the destination on the map. */
@Composable
fun PickOnMapBanner(modifier: Modifier, onCancel: () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Press and hold on the map where you're going", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
