package com.safecircle.app.service

import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.IBinder
import android.text.format.DateUtils
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.firebase.Timestamp
import com.safecircle.app.SafeCircleApp
import com.safecircle.app.data.BatteryAction
import com.safecircle.app.data.BatteryState
import com.safecircle.app.data.BatteryWatch
import com.safecircle.app.data.Geo
import com.safecircle.app.data.Journey
import com.safecircle.app.data.JourneyProblem
import com.safecircle.app.data.JourneyRules
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.StillnessTracker
import com.safecircle.app.data.Trail
import com.safecircle.app.data.model.TrailPoint
import com.safecircle.app.data.model.AlertType
import com.safecircle.app.data.model.MemberLocation
import com.safecircle.app.data.model.MemberStatus
import com.safecircle.app.data.model.QuietCause
import com.safecircle.app.ml.MotionDetector
import com.safecircle.app.ml.MotionEvent
import com.safecircle.app.ml.ScreamDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Guardian mode": a foreground service that keeps running with the screen off and
 *  1. shares live location with the user's circles for the time they chose (see LocationSharing),
 *  2. runs the AI detectors (scream audio + fall/struggle motion),
 *  3. listens for alerts from other circle members and notifies the user,
 *  4. watches the battery: warns the user, tells the circle when it gets very low, and sends a
 *     last message when the phone switches off (see BatteryWatch).
 *
 * When a detector fires, a 10-second cancellable countdown starts before the SOS is sent.
 * That gives the user a chance to cancel a false alarm.
 */
class GuardianService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val container by lazy { (application as SafeCircleApp).container }

    private var screamDetector: ScreamDetector? = null
    private var motionDetector: MotionDetector? = null
    private var pendingSos: Job? = null
    private var lastSosAt = 0L
    private var started = false
    private var myUid: String? = null
    private var useMic = false
    private var useMotion = false
    @Volatile private var groupIds = emptyList<String>()
    @Volatile private var sharingNow = false
    @Volatile private var trail = emptyList<TrailPoint>()
    private val stillness = StillnessTracker()
    @Volatile private var lastJourneyStart: Long? = null
    @Volatile private var arrivingFor: Long? = null
    private val startedAt = Timestamp.now()
    @Volatile private var battery: BatteryState? = null
    private val batteryWatch = BatteryWatch()
    @Volatile private var shuttingDown = false
    private var batteryReceiver: BroadcastReceiver? = null
    private var shutdownReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_CANCEL_SOS -> { cancelPendingSos(); return START_STICKY }
            ACTION_EXTEND_SHARING -> { if (started) container.sharing.extend() else stopSelf(); return START_STICKY }
            ACTION_STOP_SHARING -> { if (started) container.sharing.stop() else stopSelf(); return START_STICKY }
            ACTION_JOURNEY_OK -> {
                if (started) scope.launch {
                    if (container.journeys.answerOk() == JourneyProblem.STUCK) stillness.reset(System.currentTimeMillis())
                    Notifications.cancel(this@GuardianService, Notifications.ID_JOURNEY)
                } else stopSelf()
                return START_STICKY
            }
        }
        if (!started) startGuardian()
        return START_STICKY
    }

    private fun startGuardian() {
        val uid = container.auth.currentUser?.uid
        if (uid == null || !has(Manifest.permission.ACCESS_FINE_LOCATION)) { stopSelf(); return }
        started = true
        myUid = uid

        useMic = container.settings.screamDetection.value && has(Manifest.permission.RECORD_AUDIO)
        useMotion = container.settings.motionDetection.value

        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (useMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val sharing = container.sharing
        val detail = guardianDetail(sharing.until.value, sharing.sos.value, container.journeys.active.value, System.currentTimeMillis())
        try {
            ServiceCompat.startForeground(this, Notifications.ID_GUARDIAN, Notifications.guardian(this, detail), type)
        } catch (e: Exception) {
            // Android 12+ refuses location/mic foreground services started from the background
            // (e.g. after a sticky restart). The user simply re-enables guardian mode in the app.
            started = false
            stopSelf()
            return
        }
        _running.value = true

        val name = container.auth.displayName
        val groupIdsFlow = container.groups.myGroups(uid)
            .map { list -> list.map { it.id } }
            .catch { emit(emptyList()) }
            .distinctUntilChanged()
        scope.launch {
            groupIdsFlow.collect {
                groupIds = it
                battery?.let { b -> checkBattery(b) } // circles just loaded: a pending 10% alert can go out now
            }
        }

        // 1. Live location → every circle, but only while LocationSharing says so
        //    (timer still running, or an SOS is active).
        scope.launch {
            combine(sharing.until, sharing.sos) { until, sos -> until to sos }
                .distinctUntilChanged()
                .collectLatest { (until, sos) ->
                    if (LocationSharing.isSharing(until, sos, System.currentTimeMillis())) {
                        if (!sharingNow) trail = emptyList() // a new sharing session starts a new trail
                        sharingNow = true
                        battery?.let { checkBattery(it) } // already low when sharing starts? tell the circle now
                        shareLiveLocation(uid, name, if (sos) LocationSharing.FOREVER else until)
                    } else if (sharingNow) {
                        sharingNow = false
                        container.locations.stopSharing(uid, groupIds)
                    }
                }
        }

        // 1b. The timer: warn 5 min before the end, stop at the end, keep the notification's countdown fresh.
        scope.launch { runSharingTimer() }

        // 1c. Circle members' journeys: warn if someone is overdue and their phone went quiet.
        scope.launch { watchCircleJourneys(uid, groupIdsFlow) }

        // 2. AI detectors.
        if (useMic) {
            screamDetector = ScreamDetector(this) { label, score -> onDanger(AlertType.SCREAM, score, label) }
                .also { it.start(scope) }
        }
        if (useMotion) {
            motionDetector = MotionDetector(this) { event ->
                onDanger(if (event == MotionEvent.FALL) AlertType.FALL else AlertType.STRUGGLE, 1f, event.name) // rule-based: no model score
            }.also { it.start() }
        }

        // 3. Alerts from other members of my circles.
        scope.launch { listenForCircleAlerts(uid, groupIdsFlow) }

        // 4. Battery and switching off.
        watchBattery(uid, name)
    }

    /**
     * Android announces every battery change (a "sticky" broadcast: registering also delivers the
     * current level at once) and, a few seconds before powering off, ACTION_SHUTDOWN.
     */
    private fun watchBattery(uid: String, name: String) {
        batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level < 0 || scale <= 0) return
                val state = BatteryState(
                    percent = level * 100 / scale,
                    charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                )
                if (state == battery) return // also sent for temperature/voltage changes: ignore those
                battery = state
                checkBattery(state)
            }
        }
        ContextCompat.registerReceiver(this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)

        shutdownReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                shuttingDown = true
                if (!sharingNow) return // the circle can't see us anyway, so there is nothing to say
                // Android gives a few seconds: send the last message in one go and wait for it.
                // Its own scope: the service may be destroyed meanwhile, and that must not cancel this.
                val pending = goAsync()
                val ids = groupIds
                val loc = container.locations.lastKnown
                val writes = listOfNotNull(
                    container.locations.markPhoneOff(uid, ids, battery),
                    container.alerts.create(ids, uid, name, AlertType.PHONE_OFF, 1f, loc?.latitude, loc?.longitude, battery?.percent),
                )
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        withTimeoutOrNull(SHUTDOWN_WAIT_MS) { writes.forEach { runCatching { it.await() } } }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(this, shutdownReceiver, IntentFilter(Intent.ACTION_SHUTDOWN), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Called on each new battery reading (main thread) and when sharing starts (background). */
    private fun checkBattery(state: BatteryState) {
        // The circle can only be told while sharing, and once we know which circles we're in.
        val canTellCircle = sharingNow && groupIds.isNotEmpty()
        val action = synchronized(batteryWatch) { batteryWatch.update(state, canTellCircle) } ?: return
        when (action) {
            BatteryAction.WARN_SELF ->
                Notifications.notify(this, Notifications.ID_BATTERY, Notifications.batteryLow(this, state.percent, circleTold = false, sharing = sharingNow))
            BatteryAction.WARN_CIRCLE -> {
                val uid = myUid ?: return
                val loc = container.locations.lastKnown
                container.alerts.create(groupIds, uid, container.auth.displayName, AlertType.LOW_BATTERY, 1f, loc?.latitude, loc?.longitude, state.percent)
                Notifications.notify(this, Notifications.ID_BATTERY, Notifications.batteryLow(this, state.percent, circleTold = true, sharing = true))
            }
        }
    }

    /**
     * Sends a position when the user moves, plus a once-a-minute heartbeat (see Geo.shouldPublish).
     * The trail rides along in the same write. It lives in a field, not here, so "+30 min"
     * (which restarts this function) doesn't wipe it.
     */
    private suspend fun shareLiveLocation(uid: String, name: String, until: Long?) {
        var lastLat: Double? = null
        var lastLng: Double? = null
        var lastSentAt = 0L
        container.locations.updates().collect { loc ->
            val now = System.currentTimeMillis()
            trail = Trail.add(trail, loc.latitude, loc.longitude, loc.accuracy, now)
            onJourneyFix(loc.latitude, loc.longitude, now)
            val ids = groupIds
            if (ids.isNotEmpty() && Geo.shouldPublish(lastLat, lastLng, lastSentAt, loc.latitude, loc.longitude, now)) {
                container.locations.publish(uid, name, ids, loc, until = until, trail = trail, battery = battery)
                lastLat = loc.latitude; lastLng = loc.longitude; lastSentAt = now
            }
        }
    }

    private suspend fun runSharingTimer() {
        val sharing = container.sharing
        val ticker = flow { while (true) { emit(Unit); delay(15_000) } }
        var warned = false
        var lastUntil: Long? = null
        combine(sharing.until, sharing.sos, container.journeys.active, ticker) { until, sos, _, _ -> until to sos }.collect { (until, sos) ->
            val now = System.currentTimeMillis()
            checkJourney(now)
            if (until != lastUntil) {
                // Started again or extended: a fresh timer, and old "ends soon"/"ended" messages are out of date.
                lastUntil = until
                warned = false
                if (until != null) Notifications.cancel(this, Notifications.ID_SHARING)
            }
            if (!sos && until != null && until != LocationSharing.FOREVER) {
                val left = until - now
                if (left <= 0) {
                    sharing.stop() // the sharing loop above sees this and deletes the position
                    Notifications.notify(this, Notifications.ID_SHARING, Notifications.sharingEnded(this))
                } else if (left <= LocationSharing.WARN_BEFORE_END_MS && !warned) {
                    warned = true
                    val minutes = ((left + LocationSharing.MINUTE - 1) / LocationSharing.MINUTE).toInt()
                    Notifications.notify(this, Notifications.ID_SHARING, Notifications.sharingEndsSoon(this, minutes))
                }
            }
            val until2 = sharing.until.value
            val journey = container.journeys.active.value
            // During an SOS or a journey, sharing can't be changed from the notification.
            val canChange = !sos && journey == null && LocationSharing.isSharing(until2, false, now)
            Notifications.notify(
                this, Notifications.ID_GUARDIAN,
                Notifications.guardian(this, guardianDetail(until2, sos, journey, now), canChangeSharing = canChange),
            )
        }
    }

    private fun guardianDetail(until: Long?, sos: Boolean, journey: Journey?, now: Long): String {
        val sharingText = when {
            sos -> "SOS: sharing location until you're safe"
            journey != null -> "Journey to ${journey.destName} · sharing until you arrive"
            until == LocationSharing.FOREVER -> "Sharing location"
            until != null && until > now -> "Sharing location · ${LocationSharing.remainingText(until, now)}"
            else -> "Location not shared"
        }
        return listOfNotNull(sharingText, "listening for distress".takeIf { useMic }, "motion detection".takeIf { useMotion })
            .joinToString(" · ")
    }

    /** Each GPS fix during a journey: remember movement (for "stuck") and notice arrival. */
    private fun onJourneyFix(lat: Double, lng: Double, now: Long) {
        val j = container.journeys.active.value ?: return
        stillness.update(lat, lng, now)
        if (!JourneyRules.hasArrived(j, lat, lng) || arrivingFor == j.startedAt) return
        arrivingFor = j.startedAt // two quick fixes must not announce the arrival twice
        scope.launch {
            container.journeys.arrived()
            Notifications.cancel(this@GuardianService, Notifications.ID_JOURNEY)
            Notifications.notify(this@GuardianService, Notifications.ID_JOURNEY, Notifications.journeyArrived(this@GuardianService, j.destName))
        }
    }

    /** Every timer tick during a journey: late? stuck? Ask "Are you OK?", and raise the alarm if unanswered. */
    private suspend fun checkJourney(now: Long) {
        val journeys = container.journeys
        val j = journeys.active.value
        if (j == null) { lastJourneyStart = null; return }
        if (j.startedAt != lastJourneyStart) { lastJourneyStart = j.startedAt; stillness.reset(now) }

        val check = journeys.check.value
        if (check != null) {
            if (now >= check.deadline) {
                Notifications.cancel(this, Notifications.ID_JOURNEY)
                raiseJourneyAlarm(j, check.problem)
            } else {
                val secondsLeft = (check.deadline - now + 999) / 1000
                Notifications.notify(this, Notifications.ID_JOURNEY, Notifications.journeyCheck(this, check.problem == JourneyProblem.LATE, j.destName, secondsLeft))
            }
            return
        }
        if (j.alarmed) return
        val problem = when {
            JourneyRules.isLate(j.expectedBy, now) -> JourneyProblem.LATE
            stillness.isStuck(now) -> JourneyProblem.STUCK
            else -> return
        }
        journeys.startCheck(problem, now)
        Notifications.notify(
            this, Notifications.ID_JOURNEY,
            Notifications.journeyCheck(this, problem == JourneyProblem.LATE, j.destName, JourneyRules.CHECK_RESPONSE_MS / 1000),
        )
    }

    /** No answer to "Are you OK?": like an automatic SOS (circle alert + SMS), and Test mode applies. */
    private suspend fun raiseJourneyAlarm(j: Journey, problem: JourneyProblem) {
        container.journeys.markAlarmed()
        val type = if (problem == JourneyProblem.LATE) AlertType.JOURNEY_LATE else AlertType.JOURNEY_STUCK
        val expected = DateUtils.formatDateTime(this, j.expectedBy, DateUtils.FORMAT_SHOW_TIME)
        val extra = "Was going to ${j.destName}, expected by $expected."
        if (container.settings.testMode.value) {
            Notifications.notify(
                this, Notifications.ID_SOS_SENT,
                Notifications.testAlert(this, "Would have sent: ${type.label}. $extra No answer to \"Are you OK?\"."),
            )
            return
        }
        lastSosAt = System.currentTimeMillis()
        val result = container.sos.trigger(type, 1f, extra)
        Notifications.notify(
            this, Notifications.ID_SOS_SENT,
            Notifications.sosSent(this, "SMS to ${result.smsSent} contact(s), ${result.circlesNotified} circle(s) alerted."),
        )
    }

    /**
     * On this phone, for OTHER members: someone's journey is well past its expected time and
     * their phone isn't updating (dead battery, no signal, switched off). Their own phone can't
     * warn anyone then, so we do. Works only while this phone's Guardian mode is on.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun watchCircleJourneys(uid: String, groupIds: Flow<List<String>>) {
        val warned = HashSet<String>()
        val ticker = flow { while (true) { emit(Unit); delay(30_000) } }
        groupIds.flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptyList())
            else combine(ids.map { id -> container.groups.journeys(id).catch { emit(emptyList()) } }) { lists -> lists.flatMap { it } }
        }
            .combine(ticker) { members, _ -> members }
            .catch { }
            .collect { members ->
                val now = System.currentTimeMillis()
                members.forEach { m ->
                    val j = m.journey ?: return@forEach
                    val key = "${m.uid}:${j.startedAt}:${j.expectedBy}"
                    if (m.uid == uid || key in warned || !JourneyRules.isOverdueForWatchers(j.expectedBy, now)) return@forEach
                    // A phone that's still updating (or already sent an SOS) handles it itself.
                    val status = m.status(now)
                    if (status == MemberStatus.LIVE || status == MemberStatus.SOS) return@forEach
                    warned += key
                    val expected = DateUtils.formatDateTime(this, j.expectedBy, DateUtils.FORMAT_SHOW_TIME)
                    Notifications.notify(this, key.hashCode(), Notifications.journeyOverdue(this, m.name, j.destName, expected, quietReason(m)))
                }
            }
    }

    /** "Their phone switched off at 10:12 PM (battery 2%)." or null if we don't know why it's quiet. */
    private fun quietReason(m: MemberLocation): String? {
        val pct = m.battery?.let { " (battery $it%)" } ?: ""
        return when (m.quietCause) {
            QuietCause.SWITCHED_OFF -> m.phoneOffAt?.let {
                "Their phone switched off at ${DateUtils.formatDateTime(this, it.toDate().time, DateUtils.FORMAT_SHOW_TIME)}$pct."
            }
            QuietCause.BATTERY_LIKELY_DEAD -> "Their battery was nearly empty$pct, so the phone has probably died."
            QuietCause.UNKNOWN -> null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun listenForCircleAlerts(uid: String, groupIds: kotlinx.coroutines.flow.Flow<List<String>>) {
        val seen = HashSet<String>()
        groupIds.flatMapLatest { container.alerts.alertsForGroups(it) }
            .catch { }
            .collect { alerts ->
                alerts.filter { it.uid != uid && it.id !in seen && (it.createdAt ?: startedAt) > startedAt }
                    .forEach { alert ->
                        seen += alert.id
                        Notifications.notify(this, alert.id.hashCode(), Notifications.circleAlert(this, alert))
                    }
            }
    }

    /** Called by a detector. Starts the cancellable countdown unless one is already running. */
    @Synchronized
    private fun onDanger(type: AlertType, confidence: Float, reason: String) {
        if (pendingSos?.isActive == true) return
        if (System.currentTimeMillis() - lastSosAt < SOS_COOLDOWN_MS) return
        pendingSos = scope.launch {
            for (s in COUNTDOWN_SECONDS downTo 1) {
                Notifications.notify(this@GuardianService, Notifications.ID_COUNTDOWN, Notifications.countdown(this@GuardianService, type, s))
                delay(1_000)
            }
            Notifications.cancel(this@GuardianService, Notifications.ID_COUNTDOWN)
            if (container.settings.testMode.value) {
                // No SMS, no circle alert, no cooldown: just report what was detected.
                val score = if (type == AlertType.SCREAM) " (score ${"%.2f".format(confidence)})" else ""
                Notifications.notify(
                    this@GuardianService, Notifications.ID_SOS_SENT,
                    Notifications.testAlert(this@GuardianService, "Would have sent: ${type.label}$score. Detector: $reason."),
                )
                return@launch
            }
            lastSosAt = System.currentTimeMillis()
            val result = container.sos.trigger(type, confidence)
            Notifications.notify(
                this@GuardianService, Notifications.ID_SOS_SENT,
                Notifications.sosSent(this@GuardianService, "SMS to ${result.smsSent} contact(s), ${result.circlesNotified} circle(s) alerted."),
            )
        }
    }

    @Synchronized
    private fun cancelPendingSos() {
        pendingSos?.cancel()
        pendingSos = null
        Notifications.cancel(this, Notifications.ID_COUNTDOWN)
    }

    override fun onDestroy() {
        batteryReceiver?.let { unregisterReceiver(it) }
        shutdownReceiver?.let { unregisterReceiver(it) }
        Notifications.cancel(this, Notifications.ID_BATTERY)
        if (shuttingDown) {
            // The phone is powering off, not the user turning Guardian off: leave the dot, the
            // "switched off" note and any journey in place, so the circle can still be warned.
            scope.cancel()
            screamDetector?.stop()
            motionDetector?.stop()
            _running.value = false
            super.onDestroy()
            return
        }
        scope.cancel() // first, so the timer loop can't re-post the notification after this
        // Guardian off = sharing off (the circle keeps a faded "stopped sharing" dot at the last position).
        myUid?.let { container.journeys.abandon(it, groupIds) }
        if (sharingNow) myUid?.let { container.locations.stopSharing(it, groupIds) }
        container.sharing.stop()
        Notifications.cancel(this, Notifications.ID_SHARING)
        Notifications.cancel(this, Notifications.ID_JOURNEY)
        screamDetector?.stop()
        motionDetector?.stop()
        Notifications.cancel(this, Notifications.ID_COUNTDOWN)
        _running.value = false
        super.onDestroy()
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_STOP = "com.safecircle.app.STOP"
        const val ACTION_CANCEL_SOS = "com.safecircle.app.CANCEL_SOS"
        const val ACTION_EXTEND_SHARING = "com.safecircle.app.EXTEND_SHARING"
        const val ACTION_STOP_SHARING = "com.safecircle.app.STOP_SHARING"
        const val ACTION_JOURNEY_OK = "com.safecircle.app.JOURNEY_OK"
        private const val COUNTDOWN_SECONDS = 10
        private const val SOS_COOLDOWN_MS = 2 * 60_000L
        private const val SHUTDOWN_WAIT_MS = 3_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, GuardianService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, GuardianService::class.java))
    }
}
