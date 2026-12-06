package com.safecircle.app.ui.map

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.safecircle.app.data.model.MemberLocation
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/*
 * The map uses OpenStreetMap data through MapLibre (an open-source map library) and the free
 * OpenFreeMap tile server: no API key, no account, no billing.
 * Members are drawn as dots from a GeoJSON source: violet = OK, red = SOS.
 */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SOURCE_ID = "members"
private const val DOTS_LAYER = "member-dots"
private const val NAMES_LAYER = "member-names"
private val VIOLET = 0xFF7E57C2.toInt()

/** Live map of everyone in a circle. Members in SOS state show as red dots. Tap a dot for details. */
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

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var tappedUid by remember { mutableStateOf<String?>(null) }

    // Redraw the dots whenever a member moves or changes SOS state.
    LaunchedEffect(style, members) {
        style?.getSourceAs<GeoJsonSource>(SOURCE_ID)?.setGeoJson(members.toFeatures())
    }

    // Jump to the first member (preferring anyone in SOS) when a circle's data first arrives.
    val focus = members.firstOrNull { it.sos } ?: members.firstOrNull()
    LaunchedEffect(map, groupId, focus?.uid, focus?.sos) {
        val m = map ?: return@LaunchedEffect
        focus?.let { m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lng), 15.0)) }
    }

    Box(Modifier.fillMaxSize()) {
        MapLibreView(
            modifier = Modifier.fillMaxSize(),
            onReady = { m, s -> map = m; style = s },
            onMemberTap = { tappedUid = it },
        )
        Column(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g ->
                    FilterChip(selected = g.id == groupId, onClick = { selectedId = g.id }, label = { Text(g.name) })
                }
            }
            if (groups.isEmpty()) Text("Join or create a circle to see members here.")
        }
        members.firstOrNull { it.uid == tappedUid }?.let { m ->
            MemberCard(m, Modifier.align(Alignment.BottomCenter).padding(12.dp)) { tappedUid = null }
        }
    }
}

/** A MapLibre MapView inside Compose, following the screen's lifecycle (start, resume, pause, stop). */
@Composable
private fun MapLibreView(
    modifier: Modifier,
    onReady: (MapLibreMap, Style) -> Unit,
    onMemberTap: (String?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { createMapView(context, onReady, onMemberTap) }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // also replays ON_START / ON_RESUME if the screen is already showing
        onDispose {
            lifecycle.removeObserver(observer)
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun createMapView(
    context: Context,
    onReady: (MapLibreMap, Style) -> Unit,
    onMemberTap: (String?) -> Unit,
): MapView {
    MapLibre.getInstance(context.applicationContext)
    return MapView(context).apply {
        onCreate(null)
        getMapAsync { map ->
            map.cameraPosition = CameraPosition.Builder()
                .target(LatLng(20.5937, 78.9629)) // India
                .zoom(3.5)
                .build()
            map.setStyle(Style.Builder().fromUri(STYLE_URL)) { style ->
                addMemberLayers(style)
                onReady(map, style)
            }
            map.addOnMapClickListener { point ->
                // Look for a member dot within ~24 px of the tap, so small dots are easy to hit.
                val p = map.projection.toScreenLocation(point)
                val box = RectF(p.x - 24, p.y - 24, p.x + 24, p.y + 24)
                val hit = map.queryRenderedFeatures(box, DOTS_LAYER).firstOrNull()
                onMemberTap(hit?.getStringProperty("uid"))
                hit != null
            }
        }
    }
}

private fun addMemberLayers(style: Style) {
    style.addSource(GeoJsonSource(SOURCE_ID))
    style.addLayer(
        CircleLayer(DOTS_LAYER, SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(9f),
            PropertyFactory.circleColor(
                Expression.switchCase(
                    Expression.toBool(Expression.get("sos")), Expression.color(Color.RED),
                    Expression.color(VIOLET),
                )
            ),
            PropertyFactory.circleStrokeWidth(3f),
            PropertyFactory.circleStrokeColor(Color.WHITE),
        )
    )
    style.addLayer(
        SymbolLayer(NAMES_LAYER, SOURCE_ID).withProperties(
            PropertyFactory.textField(Expression.get("label")),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")), // a font the OpenFreeMap style provides
            PropertyFactory.textSize(13f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
            PropertyFactory.textColor(Color.BLACK),
            PropertyFactory.textHaloColor(Color.WHITE),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textAllowOverlap(true),
        )
    )
}

/** SOS members last, so their red dots are drawn on top. */
private fun List<MemberLocation>.toFeatures(): FeatureCollection =
    FeatureCollection.fromFeatures(sortedBy { it.sos }.map { m ->
        Feature.fromGeometry(Point.fromLngLat(m.lng, m.lat)).apply {
            addStringProperty("uid", m.uid)
            addStringProperty("label", if (m.sos) "SOS: ${m.name}" else m.name)
            addBooleanProperty("sos", m.sos)
        }
    })

@Composable
private fun MemberCard(m: MemberLocation, modifier: Modifier, onClose: () -> Unit) {
    val updated = m.updatedAt?.toDate()?.time?.let { DateUtils.getRelativeTimeSpanString(it).toString() } ?: "just now"
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (m.sos) "SOS: ${m.name}" else m.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (m.sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Text("Updated $updated", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onClose) { Text("Close") }
        }
    }
}
