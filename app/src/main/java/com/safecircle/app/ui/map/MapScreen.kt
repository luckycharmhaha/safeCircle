package com.safecircle.app.ui.map

import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import com.safecircle.app.data.model.MemberLocation
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow

/** Live map of everyone in a circle. Members in SOS state show as red pins. */
@Composable
fun MapScreen(initialGroupId: String?) {
    val c = appContainer()
    val uid = c.auth.currentUser?.uid.orEmpty()
    val groupsFlow = remember(uid) { c.groups.myGroups(uid).catch { emit(emptyList()) } }
    val groups by groupsFlow.collectAsState(initial = emptyList())

    var selectedId by rememberSaveable { mutableStateOf(initialGroupId) }
    val groupId = selectedId ?: groups.firstOrNull()?.id

    val membersFlow = remember(groupId) {
        groupId?.let { c.groups.memberLocations(it).catch { emit(emptyList()) } } ?: emptyFlow()
    }
    val members by membersFlow.collectAsState(initial = emptyList())

    val camera = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(20.5937, 78.9629), 4f) // India
    }
    // Jump to the first member (preferring anyone in SOS) when a circle's data first arrives.
    val focus = members.firstOrNull { it.sos } ?: members.firstOrNull()
    LaunchedEffect(groupId, focus?.uid, focus?.sos) {
        focus?.let { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lng), 15f)) }
    }

    Box(Modifier.fillMaxSize()) {
        GoogleMap(modifier = Modifier.fillMaxSize(), cameraPositionState = camera) {
            members.forEach { m -> key(m.uid) { MemberMarker(m) } }
        }
        Column(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g ->
                    FilterChip(selected = g.id == groupId, onClick = { selectedId = g.id }, label = { Text(g.name) })
                }
            }
            if (groups.isEmpty()) Text("Join or create a circle to see members here.")
        }
    }
}

@Composable
private fun MemberMarker(m: MemberLocation) {
    val position = LatLng(m.lat, m.lng)
    val state = remember { MarkerState(position) }
    LaunchedEffect(position) { state.position = position }
    val updated = m.updatedAt?.toDate()?.time?.let { DateUtils.getRelativeTimeSpanString(it).toString() } ?: "just now"
    Marker(
        state = state,
        title = if (m.sos) "SOS: ${m.name}" else m.name,
        snippet = "Updated $updated",
        icon = BitmapDescriptorFactory.defaultMarker(
            if (m.sos) BitmapDescriptorFactory.HUE_RED else BitmapDescriptorFactory.HUE_VIOLET
        ),
    )
}
