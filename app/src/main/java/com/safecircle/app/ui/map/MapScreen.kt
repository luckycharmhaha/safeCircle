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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.google.firebase.Timestamp
import com.safecircle.app.data.BatteryRules
import com.safecircle.app.data.Geo
import com.safecircle.app.data.JourneyRules
import com.safecircle.app.data.model.MemberLocation
import com.safecircle.app.data.model.MemberStatus
import com.safecircle.app.data.model.QuietCause
import com.safecircle.app.ui.appContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/*
 * The map uses OpenStreetMap data through MapLibre (an open-source map library) and the free
 * OpenFreeMap tile server: no API key, no account, no billing.
 * Members are drawn as dots from a GeoJSON source: violet = live, orange = still sharing but no
 * update for 3+ min, faded grey = stopped sharing (last known spot), red = SOS.
 * While sharing, a line in the same colour shows the member's recent path (their "trail").
 * On a journey, a white flag dot marks the destination, joined to the member by a dashed line.
 */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SOURCE_ID = "members"
private const val DOTS_LAYER = "member-dots"
private const val NAMES_LAYER = "member-names"
private const val TRAILS_SOURCE_ID = "trails"
private const val TRAILS_LAYER = "member-trails"
private const val DEST_SOURCE_ID = "destinations"
private const val DEST_LINES_SOURCE_ID = "destination-lines"
private const val DEST_DOTS_LAYER = "destination-dots"
private const val DEST_NAMES_LAYER = "destination-names"
private const val DEST_LINES_LAYER = "destination-lines"
private val VIOLET = 0xFF7E57C2.toInt()
private val ORANGE = 0xFFFB8C00.toInt()
private val GREY = 0xFF9E9E9E.toInt()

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

    val myJourney by c.journeys.active.collectAsState()
    val journeyCheck by c.journeys.check.collectAsState()
    val places by c.places.places.collectAsState()

    // Re-check every 15 s, so a dot changes colour even when no new data arrives
    // (every second while "Are you OK?" counts down).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(if (journeyCheck != null) 1_000 else 15_000) } }
    val context = LocalContext.current
    val onMap = members.filter { it.lat != null && it.lng != null }
    // Members with no position at all (e.g. stopped before positions were kept) are only listed.
    val noPosition = members.filter { it.lat == null || it.lng == null }

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var tappedUid by remember { mutableStateOf<String?>(null) }
    var followUid by rememberSaveable { mutableStateOf<String?>(null) }

    // Journey set-up: "Where are you going?" -> (maybe "choose on the map") -> "Start journey".
    var askDestination by remember { mutableStateOf(false) }
    var pickingOnMap by remember { mutableStateOf(false) }
    var setupDest by remember { mutableStateOf<Destination?>(null) }
    var myPos by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(askDestination, setupDest) {
        if (askDestination || setupDest != null) {
            c.locations.currentLocation()?.let { myPos = it.latitude to it.longitude }
        }
    }
    LaunchedEffect(message) { if (message != null) { delay(5_000); message = null } }

    // Redraw the dots whenever a member moves, changes state, or goes quiet.
    LaunchedEffect(style, onMap, now) {
        style?.getSourceAs<GeoJsonSource>(SOURCE_ID)?.setGeoJson(onMap.toFeatures(now) { clockTime(context, it) })
        style?.getSourceAs<GeoJsonSource>(TRAILS_SOURCE_ID)?.setGeoJson(onMap.toTrailFeatures(now))
        style?.getSourceAs<GeoJsonSource>(DEST_SOURCE_ID)?.setGeoJson(members.toDestinationFeatures(now) { clock(context, it) })
        style?.getSourceAs<GeoJsonSource>(DEST_LINES_SOURCE_ID)?.setGeoJson(onMap.toDestinationLines(now))
    }

    // Jump to a member once when a circle's data first arrives (SOS first, then live, then anyone),
    // and again whenever someone goes into SOS. Not on every update, or the map would keep jumping.
    val focus = onMap.minByOrNull { focusRank(it.status(now)) }
    val sosUid = onMap.firstOrNull { it.sos }?.uid
    var centeredFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(map, groupId, focus != null, sosUid) {
        val m = map ?: return@LaunchedEffect
        if (followUid != null || (centeredFor == groupId && sosUid == null)) return@LaunchedEffect
        val target = onMap.firstOrNull { it.uid == sosUid } ?: focus ?: return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.lat!!, target.lng!!), 15.0))
        centeredFor = groupId
    }

    // Follow: keep the camera on one member as they move. Dragging the map turns it off.
    val followed = onMap.firstOrNull { it.uid == followUid }
    LaunchedEffect(map, followUid, followed?.lat, followed?.lng) {
        val m = map ?: return@LaunchedEffect
        val lat = followed?.lat ?: return@LaunchedEffect
        val lng = followed.lng ?: return@LaunchedEffect
        val zoom = maxOf(m.cameraPosition.zoom, 15.0)
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), zoom), 800)
    }

    Box(Modifier.fillMaxSize()) {
        MapLibreView(
            modifier = Modifier.fillMaxSize(),
            onReady = { m, s -> map = m; style = s },
            onMemberTap = { tappedUid = it },
            onUserMovedMap = { followUid = null },
            // Press and hold: "start a journey to here" (also without "Choose on the map" first).
            onLongPress = { lat, lng ->
                if (myJourney == null) {
                    pickingOnMap = false
                    setupDest = Destination("", lat, lng)
                }
            },
        )
        Column(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g ->
                    FilterChip(selected = g.id == groupId, onClick = { selectedId = g.id }, label = { Text(g.name) })
                }
            }
            if (groups.isEmpty()) Text("Join or create a circle to see members here.")
            if (noPosition.isNotEmpty()) StoppedList(noPosition, myUid = uid, Modifier.padding(top = 4.dp))
            if (pickingOnMap) PickOnMapBanner(Modifier.padding(top = 4.dp)) { pickingOnMap = false }
            message?.let { msg ->
                Card(Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(msg, Modifier.padding(12.dp)) }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val tapped = onMap.firstOrNull { it.uid == tappedUid }
            if (tapped != null) {
                MemberCard(
                    tapped, now, following = tapped.uid == followUid,
                    onFollow = { followUid = if (followUid == tapped.uid) null else tapped.uid },
                    modifier = Modifier,
                    onClose = { tappedUid = null },
                )
            } else if (followed != null) {
                FollowingBar(followed.name, Modifier) { followUid = null }
            }
            val j = myJourney
            if (j != null) {
                val me = onMap.firstOrNull { it.uid == uid }
                val left = me?.let { Geo.distanceMeters(it.lat!!, it.lng!!, j.destLat, j.destLng) }
                JourneyBar(
                    j, journeyCheck, left, now,
                    onImOk = { scope.launch { c.journeys.answerOk() } },
                    onExtend = { scope.launch { c.journeys.extend() } },
                    onEnd = { scope.launch { c.journeys.cancel() } },
                )
            } else if (!pickingOnMap) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ExtendedFloatingActionButton(
                        onClick = { askDestination = true },
                        icon = { Icon(Icons.Filled.Flag, null) },
                        text = { Text("Start journey") },
                    )
                }
            }
        }
    }

    if (askDestination) {
        DestinationDialog(
            places = places, nearLat = myPos?.first, nearLng = myPos?.second,
            onChosen = { askDestination = false; setupDest = it },
            onPickOnMap = { askDestination = false; pickingOnMap = true; message = null },
            onDeletePlace = { c.places.remove(it.id) },
            onDismiss = { askDestination = false },
        )
    }
    setupDest?.let { dest ->
        JourneySetupDialog(
            dest = dest,
            distanceM = myPos?.let { Geo.distanceMeters(it.first, it.second, dest.lat, dest.lng) },
            onStart = { name, minutes, save ->
                setupDest = null
                if (save) c.places.add(name, dest.lat, dest.lng)
                scope.launch {
                    val ok = c.journeys.start(name, dest.lat, dest.lng, minutes)
                    message = if (ok) "Journey started. Your circle can see where you're going."
                        else "Allow location first: turn on Guardian mode on the Home tab."
                }
            },
            onDismiss = { setupDest = null },
        )
    }
}

/** A MapLibre MapView inside Compose, following the screen's lifecycle (start, resume, pause, stop). */
@Composable
private fun MapLibreView(
    modifier: Modifier,
    onReady: (MapLibreMap, Style) -> Unit,
    onMemberTap: (String?) -> Unit,
    onUserMovedMap: () -> Unit,
    onLongPress: (Double, Double) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { createMapView(context, onReady, onMemberTap, onUserMovedMap, onLongPress) }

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
    onUserMovedMap: () -> Unit,
    onLongPress: (Double, Double) -> Unit,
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
            // A finger drag/pinch (not our own camera animations) means the user wants to look around.
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onUserMovedMap()
            }
            map.addOnMapLongClickListener { point -> onLongPress(point.latitude, point.longitude); true }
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
    style.addSource(GeoJsonSource(TRAILS_SOURCE_ID))
    style.addLayer(
        LineLayer(TRAILS_LAYER, TRAILS_SOURCE_ID).withProperties(
            PropertyFactory.lineWidth(4f),
            PropertyFactory.lineOpacity(0.7f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(
                Expression.match(
                    Expression.get("state"), Expression.color(VIOLET),
                    Expression.stop("sos", Expression.color(Color.RED)),
                    Expression.stop("stale", Expression.color(ORANGE)),
                )
            ),
        )
    )
    style.addSource(GeoJsonSource(DEST_LINES_SOURCE_ID))
    style.addLayer(
        LineLayer(DEST_LINES_LAYER, DEST_LINES_SOURCE_ID).withProperties(
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineColor(Color.DKGRAY),
            PropertyFactory.lineOpacity(0.6f),
            PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
        )
    )
    style.addSource(GeoJsonSource(DEST_SOURCE_ID))
    style.addLayer(
        CircleLayer(DEST_DOTS_LAYER, DEST_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(3f),
            PropertyFactory.circleStrokeColor(
                Expression.switchCase(Expression.toBool(Expression.get("late")), Expression.color(Color.RED), Expression.color(Color.DKGRAY))
            ),
        )
    )
    style.addLayer(
        SymbolLayer(DEST_NAMES_LAYER, DEST_SOURCE_ID).withProperties(
            PropertyFactory.textField(Expression.get("label")),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 1.0f)),
            PropertyFactory.textColor(
                Expression.switchCase(Expression.toBool(Expression.get("late")), Expression.color(Color.RED), Expression.color(Color.DKGRAY))
            ),
            PropertyFactory.textHaloColor(Color.WHITE),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textAllowOverlap(true),
        )
    )
    style.addSource(GeoJsonSource(SOURCE_ID))
    style.addLayer(
        CircleLayer(DOTS_LAYER, SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(9f),
            PropertyFactory.circleColor(
                Expression.match(
                    Expression.get("state"), Expression.color(VIOLET),
                    Expression.stop("sos", Expression.color(Color.RED)),
                    Expression.stop("stale", Expression.color(ORANGE)),
                    Expression.stop("stopped", Expression.color(GREY)),
                )
            ),
            // Stopped = only the last known spot, so it's drawn faded.
            PropertyFactory.circleOpacity(
                Expression.match(Expression.get("state"), Expression.literal(1f), Expression.stop("stopped", Expression.literal(0.6f)))
            ),
            PropertyFactory.circleStrokeOpacity(
                Expression.match(Expression.get("state"), Expression.literal(1f), Expression.stop("stopped", Expression.literal(0.6f)))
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

private fun focusRank(s: MemberStatus) = when (s) {
    MemberStatus.SOS -> 0
    MemberStatus.LIVE -> 1
    MemberStatus.STALE -> 2
    MemberStatus.STOPPED -> 3
}

/**
 * Members with a position become dots. Drawn in order stopped, stale, live, SOS, so the most
 * important dots end up on top. [clock] formats a time like "9:40 PM".
 */
private fun List<MemberLocation>.toFeatures(now: Long, clock: (Timestamp?) -> String?): FeatureCollection =
    FeatureCollection.fromFeatures(sortedByDescending { focusRank(it.status(now)) }.mapNotNull { m ->
        val lat = m.lat ?: return@mapNotNull null
        val lng = m.lng ?: return@mapNotNull null
        val status = m.status(now)
        Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
            addStringProperty("uid", m.uid)
            addStringProperty("state", status.name.lowercase())
            addStringProperty(
                "label",
                when (status) {
                    MemberStatus.SOS -> "SOS: ${m.name}"
                    MemberStatus.STALE -> when (m.quietCause) {
                        QuietCause.SWITCHED_OFF -> "${m.name} · phone off"
                        QuietCause.BATTERY_LIKELY_DEAD -> "${m.name} · battery died?"
                        QuietCause.UNKNOWN -> "${m.name} · ${ago(m.updatedAt, now)}"
                    }
                    MemberStatus.STOPPED -> clock(m.endedAt)?.let { "${m.name} · stopped sharing at $it" } ?: "${m.name} · stopped sharing"
                    MemberStatus.LIVE -> m.name
                },
            )
        }
    })

/** One line per member who is sharing: their trail, ending at where they are now. */
private fun List<MemberLocation>.toTrailFeatures(now: Long): FeatureCollection =
    FeatureCollection.fromFeatures(mapNotNull { m ->
        val status = m.status(now)
        if (status == MemberStatus.STOPPED) return@mapNotNull null
        val points = m.trail.map { Point.fromLngLat(it.lng, it.lat) } + Point.fromLngLat(m.lng!!, m.lat!!)
        if (points.size < 2) return@mapNotNull null
        Feature.fromGeometry(LineString.fromLngLats(points)).apply {
            addStringProperty("state", status.name.lowercase())
        }
    })

/** A flag dot at each journey's destination: "Asha → Home · by 10:40 PM" (red when late). */
private fun List<MemberLocation>.toDestinationFeatures(now: Long, clock: (Long) -> String): FeatureCollection =
    FeatureCollection.fromFeatures(mapNotNull { m ->
        val j = m.journey ?: return@mapNotNull null
        val late = JourneyRules.isLate(j.expectedBy, now)
        Feature.fromGeometry(Point.fromLngLat(j.destLng, j.destLat)).apply {
            addStringProperty("label", "${m.name} → ${j.destName} · " + if (late) "LATE" else "by ${clock(j.expectedBy)}")
            addBooleanProperty("late", late)
        }
    })

/** Dashed line from each travelling member to their destination. */
private fun List<MemberLocation>.toDestinationLines(now: Long): FeatureCollection =
    FeatureCollection.fromFeatures(mapNotNull { m ->
        val j = m.journey ?: return@mapNotNull null
        if (m.status(now) == MemberStatus.STOPPED) return@mapNotNull null
        Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(m.lng!!, m.lat!!), Point.fromLngLat(j.destLng, j.destLat))))
    })

private fun ago(t: Timestamp?, now: Long): String =
    t?.let { DateUtils.getRelativeTimeSpanString(it.toDate().time, now, DateUtils.MINUTE_IN_MILLIS).toString() } ?: "just now"

/** "9:40 PM" today, "5 Dec, 9:40 PM" on another day. */
private fun clockTime(context: Context, t: Timestamp?): String? {
    val ms = t?.toDate()?.time ?: return null
    val flags = DateUtils.FORMAT_SHOW_TIME or
        if (DateUtils.isToday(ms)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(context, ms, flags)
}

/** Members with no position on record: no dot, just when they stopped. */
@Composable
private fun StoppedList(members: List<MemberLocation>, myUid: String, modifier: Modifier) {
    val context = LocalContext.current
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            members.sortedByDescending { it.endedAt?.toDate()?.time ?: 0L }.forEach { m ->
                val who = if (m.uid == myUid) "You" else m.name
                val time = clockTime(context, m.endedAt)
                Text(
                    if (time != null) "$who · stopped sharing at $time" else "$who · not sharing",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MemberCard(
    m: MemberLocation, now: Long, following: Boolean, onFollow: () -> Unit,
    modifier: Modifier, onClose: () -> Unit,
) {
    val context = LocalContext.current
    val status = m.status(now)
    val updated = ago(m.updatedAt, now)
    val pct = m.battery?.let { " (battery $it%)" } ?: ""
    val detail = when {
        status == MemberStatus.STOPPED ->
            "Stopped sharing at ${clockTime(context, m.endedAt) ?: "an unknown time"}. This is the last known location."
        status == MemberStatus.STALE -> when (m.quietCause) {
            QuietCause.SWITCHED_OFF ->
                "Phone switched off at ${clockTime(context, m.phoneOffAt) ?: "an unknown time"}$pct. This is the last known location."
            QuietCause.BATTERY_LIKELY_DEAD ->
                "Phone likely died at ${clockTime(context, m.updatedAt) ?: "an unknown time"}$pct. This is the last known location."
            QuietCause.UNKNOWN -> "Last seen $updated. No signal, or the phone is off?"
        }
        m.sos -> "Updated $updated · sharing until they're safe"
        m.sharingUntil == null -> "Updated $updated · sharing until they stop"
        else -> "Updated $updated · sharing until ${clockTime(context, m.sharingUntil)}"
    }
    // Battery of a phone that is still updating: "Battery 34%", "Battery 8% (charging)".
    val batteryLine = m.battery?.takeIf { status == MemberStatus.LIVE || status == MemberStatus.SOS }?.let {
        "Battery $it%" + if (m.charging) " (charging)" else ""
    }
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (m.sos) "SOS: ${m.name}" else m.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (m.sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Text(detail, style = MaterialTheme.typography.bodySmall)
                batteryLine?.let {
                    val low = (m.battery ?: 100) <= BatteryRules.CIRCLE_WARN_PERCENT && !m.charging
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                m.journey?.let { j ->
                    Text(
                        "Going to ${j.destName} · expected by ${clock(context, j.expectedBy)}" +
                            if (JourneyRules.isLate(j.expectedBy, now)) " (late)" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (status != MemberStatus.STOPPED) {
                TextButton(onClick = onFollow) { Text(if (following) "Unfollow" else "Follow") }
            }
            TextButton(onClick = onClose) { Text("Close") }
        }
    }
}

/** Shown at the bottom while following someone, so it's clear why the map keeps moving. */
@Composable
private fun FollowingBar(name: String, modifier: Modifier, onStop: () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Following $name", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onStop) { Text("Stop") }
        }
    }
}
