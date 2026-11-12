package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.utils.ResponderText
import com.rescuecircle.routing.graph.PlaceLabel
import android.annotation.SuppressLint
import android.content.Intent
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityAdminNavigationBinding
import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.NavigationRequest
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.RouteProgress
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.routing.graph.LocalGraphRouteProvider
import com.rescuecircle.ui.admin.navigation.Compass
import com.rescuecircle.ui.admin.navigation.NavMap
import com.rescuecircle.ui.admin.navigation.NavMode
import com.rescuecircle.ui.admin.navigation.NavStep
import com.rescuecircle.ui.admin.navigation.NavText
import com.rescuecircle.ui.admin.navigation.NavigationEngine
import com.rescuecircle.ui.admin.navigation.ThrottledPosition
import com.rescuecircle.ui.admin.navigation.snapRadiusM
import kotlinx.coroutines.launch

/** Below this speed the GPS bearing is noise, so the map keeps its last heading. */
private const val MIN_HEADING_SPEED_M_S = 1.5f
/** Log tag; positions are never logged, only distances and angles. */
private const val TAG = "RCNav"

/**
 * Guides the responder to the incident. The decisions for each GPS fix (arrived, walking, emergency
 * line, on the road, off route, reroute) are [NavigationEngine]'s; [NavMap] draws, [NavText] words
 * the figures. This class connects them to the screen, the GPS and Firestore.
 */
class AdminNavigationActivity : LocationAwareAdminActivity() {

    private lateinit var b: ActivityAdminNavigationBinding
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) { result.lastLocation?.let(::onLocationChanged) }
    }
    private lateinit var engine: NavigationEngine
    private lateinit var navMap: NavMap
    private val compass by lazy { Compass(this) { navMap.setFacing(it); logCompass(it) } }
    private var hasCompass = false
    private var lastCompassLogAt = 0L
    private val routing by lazy { RoutingService.create(applicationContext) }

    // Tracking already requested and confirmed this permission before Navigation can ever be
    // reached (Respond Now requires a GPS fix), so this screen only needs the lighter
    // Location-services check, not the full runtime-permission request.
    override val requestsRuntimePermission = false
    override val locationOffMessage = "Turn on Location to keep tracking your position while navigating."

    // Incident to mark done
    private var incidentDocId = ""
    private var replyNumber: String? = null
    private var senderName: String? = null
    private var responderFirst: String? = null
    /** The emergency route follows roads (more than the straight-line fallback's two points). */
    private var roadEmergency = false
    private var isEmergency = false
    private var incidentIsSos = false
    @Volatile private var markingDone = false

    // Reporter (Point B) — followed live so the route keeps ending on their real position
    private var reporterUserId = ""
    private var sinceMs = 0L
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var liveDestSubscription: Subscription? = null
    private val incidentRef get() = Report.reference(incidentDocId, incidentIsSos)

    // Throttle for writing the responder's live position back to the incident doc.
    private val positionWrites = ThrottledPosition()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        b = ActivityAdminNavigationBinding.inflate(layoutInflater)
        setContentView(b.root)

        val request = intent.getParcelableExtraCompat(
            NavigationRequest.EXTRA_KEY, NavigationRequest::class.java)
        if (request == null) {
            // Shouldn't happen in the normal Tracking → "Respond Now" → Navigation flow, but
            // guard against a malformed launch (e.g. from a stale task/deep link) rather than
            // silently navigating from a 0,0 placeholder.
            // A Toast, not a top message: this screen closes right away and a message tied to it would vanish
            Toast.makeText(this, "Missing navigation data", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        incidentDocId = request.docId
        replyNumber = request.replyNumber; senderName = request.senderName; responderFirst = request.responderFirst
        incidentIsSos = request.isSos
        reporterUserId = request.userId
        sinceMs = request.sinceMs
        val isEmergencyDirect = request.isEmergencyDirect
        isEmergency = isEmergencyDirect
        roadEmergency = isEmergencyDirect && request.routePoints.size > 2

        engine = NavigationEngine(
            emergency = isEmergencyDirect,
            destLat = request.destLat, destLon = request.destLon,
            startLat = request.adminLat, startLon = request.adminLon,
            routePoints = if (request.routePoints.size >= 2) request.routePoints else emptyList(),
            initialSpeedMPerSec = if (request.distanceM > 0.0 && request.durationSec > 0.0)
                request.distanceM / request.durationSec else 0.0
        )

        setupMap()
        updateDistanceEta(request.distanceM, request.durationSec)
        if (isEmergencyDirect) {
            b.tvNavInstruction.text = "EMERGENCY — roads without their rules"
            b.tvNavStatus.text = "Deviate from traffic rules only where legally permitted"
            // A real emergency route (more than two points) is drawn along its roads; only the
            // straight-line fallback is the live dashed line, drawn immediately instead of the
            // two-point "road" polyline drawRoute() would otherwise make.
            if (roadEmergency) navMap.drawRoute(engine.routePoints)
            showEmergencyLine(engine.lat, engine.lon, request.distanceM)
        } else {
            navMap.drawRoute(engine.routePoints)
            b.tvNavInstruction.text = "Follow the route to incident"
        }
        b.tvNavDestination.text = destinationText()

        b.btnCloseNav.setOnClickListener { finish() }
        b.btnMarkDoneNav.setOnClickListener { markDoneAndClose() }

        ensureLocationReady()
        startLiveDestinationListener()
    }

    /** Location is ready (services on; permission already granted before this screen exists). */
    override fun onLocationReady() {
        startLocationUpdates()
    }

    private fun destinationText() = PlaceLabel.ofBundledOrCoordinates(engine.destLat, engine.destLon)

    /**
     * Follow the reporter's live location (Point B) so the destination — and the drawn
     * route — keep tracking them if they move, instead of freezing at the coordinates
     * captured when "Respond Now" was tapped.
     */
    private fun startLiveDestinationListener() {
        // An SOS follows the person; an incident report stays at the spot it was reported from, not where the reporter is now
        if (reporterUserId.isBlank() || !incidentIsSos) return
        liveDestSubscription = repository.observeLiveLocation(
            reporterUserId,
            onError = { e -> Log.w("AdminNav", "Live destination error: ${e.message}") }
        ) { loc ->
            if (!loc.notOlderThan(sinceMs)) return@observeLiveLocation   // stale: keep the location the request came from
            val reroute = engine.onDestinationMoved(loc.latitude, loc.longitude, System.currentTimeMillis())
            navMap.moveDestination(engine.destLat, engine.destLon)
            b.tvNavDestination.text = destinationText()
            if (reroute) triggerReroute()
        }
    }

    /**
     * Texts the SOS's sender (an SOS that came in by text, so it may be offline and cannot see the app) one update, once per step
     * and SOS. Marked sent only when the text was handed over, so a failed one is tried again; never asks for the permission here.
     */
    private fun textSender(step: String, message: String) {
        val number = replyNumber ?: return
        val prefs = getSharedPreferences("admin_prefs", MODE_PRIVATE)
        val key = "$step:$incidentDocId"
        val done = prefs.getStringSet("step_texted", emptySet()).orEmpty()
        if (key in done) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (SmsHelper.sendSms(this, number, message)) prefs.edit().putStringSet("step_texted", done + key).apply()
    }

    private fun markDoneAndClose() {
        if (incidentDocId.isBlank()) { finish(); return }
        textSender("done", ResponderText.done(senderName, responderFirst))
        b.btnMarkDoneNav.isEnabled = false
        markingDone = true   // stop responder position writes from racing the completion
        lifecycleScope.launch {
            try {
                repository.markCompleted(incidentRef)
                // A Toast outlives the screen, which closes just below
                Toast.makeText(this@AdminNavigationActivity, "Incident marked as done", Toast.LENGTH_SHORT).show()
                stopLocationUpdates()
                liveDestSubscription?.cancel()
                finish()
            } catch (e: Exception) {
                markingDone = false
                b.btnMarkDoneNav.isEnabled = true
                showMessage(ErrorText.of(e))
            }
        }
    }

    private fun setupMap() {
        b.navMapView.setTileSource(MapConfig.tileSource)
        b.navMapView.setMultiTouchControls(true)
        MapConfig.addAttribution(b.navMapView)
        navMap = NavMap(b.navMapView)
        navMap.setup(engine.lat, engine.lon, engine.destLat, engine.destLon)
        navMap.enableDrivingView()
        navMap.enableGestures()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        // one fused stream (GPS + sensors) replaces the separate GPS and network listeners that made the pin hop
        fused.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L).setMinUpdateIntervalMillis(1_000L).setMinUpdateDistanceMeters(1f).build(),
            locationCallback, Looper.getMainLooper())
            .addOnFailureListener { showMessage("Location unavailable — check Google Play services and Location settings", long = true) }
    }

    private fun onLocationChanged(location: Location) {
        val now = System.currentTimeMillis()
        val step = engine.onFix(
            location.latitude, location.longitude,
            if (location.hasAccuracy()) location.accuracy else null, now
        ) ?: return Unit.also { Log.d(TAG, "fix ignored, accuracy ${location.accuracy} m") }   // a coarse fix
        Log.d(TAG, "fix acc=${if (location.hasAccuracy()) location.accuracy else -1f} m, ${RouteProgress.distanceToRoute(engine.routePoints, engine.lat, engine.lon).toInt()} m from route, step=${step.javaClass.simpleName}" +
            when (step) { is NavStep.OnRoad -> " reroute=${step.reroute}"; is NavStep.EmergencyLine -> " reroute=${step.reroute}"; else -> "" })

        // On a road route the pin sits on the road when the fix is within GPS noise of it; the engine keeps the raw fix for off-route checks
        val onRoad = if (step is NavStep.OnRoad || (step is NavStep.EmergencyLine && roadEmergency))
            RouteProgress.closest(engine.routePoints, engine.lat, engine.lon)?.takeIf { it.distM <= snapRadiusM(if (location.hasAccuracy()) location.accuracy else null) } else null
        navMap.moveAdmin(onRoad?.lat ?: engine.lat, onRoad?.lon ?: engine.lon)
        // Face the way the responder is moving; a standing or crawling fix has no reliable bearing
        if (onRoad != null) {
            // GPS bearing is erratic when slow; the road segment's own direction keeps the map aligned with the road
            val (a, b2) = engine.routePoints[onRoad.segment] to engine.routePoints[onRoad.segment + 1]
            face(com.rescuecircle.utils.GeoUtils.bearingDegrees(a.first, a.second, b2.first, b2.second))
        } else if (location.hasBearing() && location.hasSpeed() && location.speed > MIN_HEADING_SPEED_M_S) {
            face(location.bearing.toDouble())
        }
        writeResponderPositionIfDue(now)

        when (step) {
            NavStep.InitialReroute -> triggerReroute()

            is NavStep.Arrived -> {
                textSender("arrived", ResponderText.arrived(senderName, responderFirst))
                if (step.emergency) {
                    // Direct-line emergency route: nothing further to follow, stop as before
                    b.tvNavInstruction.text = "Arrived at incident!"
                    b.tvNavStatus.text = "On scene"
                    navMap.clearLines()
                    updateDistanceEta(0.0, 0.0)
                    // updates keep running: one stray fix within 8 m must not freeze the pin for good
                } else {
                    navMap.clearLines()   // the trail from where the trip began is of no use at the incident
                    b.tvNavInstruction.text = "Arrived at incident!"
                    b.tvNavStatus.text = "Walking mode — on scene"
                    updateDistanceEta(0.0, 0.0)
                }
            }

            is NavStep.EmergencyLine -> {
                showEmergencyLine(engine.lat, engine.lon, step.distM, step.bearingDeg, step.etaSec)
                if (roadEmergency) { if (step.reroute) triggerReroute() else trimPassedRoute() }
            }

            is NavStep.WalkingLine -> showWalkingLine(step)

            is NavStep.OnRoad -> {
                if (step.leftWalking) {
                    navMap.clearDirectLine()
                    navMap.dimRoute(false)
                }
                if (step.reroute) triggerReroute() else trimPassedRoute()
                step.hint?.let { b.tvNavInstruction.text = NavText.roadInstruction(it.bearingDeg, it.distM) }
                updateDistanceEta(step.remainingM, step.etaSec)
            }
        }
    }

    /** Drops the stretch of the drawn road route the responder has already passed. */
    private fun trimPassedRoute() {
        RouteProgress.remainingPoints(engine.routePoints, engine.lat, engine.lon)?.let { navMap.trimRoute(it) }
    }

    /** Periodically push the responder's live position so the reporter's app shows real movement. */
    private fun writeResponderPositionIfDue(now: Long) {
        if (incidentDocId.isBlank() || markingDone) return
        if (!positionWrites.shouldWrite(engine.lat, engine.lon, now)) return
        val lat = engine.lat
        val lon = engine.lon
        lifecycleScope.launch {
            try { repository.updateResponderPosition(incidentRef, lat, lon) }
            catch (e: Exception) { Log.w("AdminNav", "responder pos write failed: ${e.message}") }
        }
    }

    /**
     * Walking mode: a live dashed straight line from the responder to the exact destination,
     * re-pointed on every fix so a direction change shows on the very next update.
     */
    private fun showWalkingLine(step: NavStep.WalkingLine) {
        if (step.justEntered) {
            b.tvNavStatus.text = "Walking mode — close to incident"
            showMessage("Walking mode — follow the dashed line")
            // Dim the road route since we've left it for a direct line the rest of the way.
            navMap.dimRoute(true)
        }
        navMap.showDirectLine(engine.lat, engine.lon, engine.destLat, engine.destLon, "#00C853", floatArrayOf(22f, 16f))
        b.tvNavInstruction.text = NavText.walkingInstruction(step.bearingDeg, step.distM)
        updateDistanceEta(step.distM, step.etaSec)
    }

    /**
     * Emergency mode: the whole trip is a live dashed line straight to the destination — there is
     * no road route to follow at all. Drawn on creation (before any fix) and on every fix.
     */
    private fun showEmergencyLine(
        fromLat: Double, fromLon: Double, distM: Double,
        bearingDeg: Double = com.rescuecircle.utils.GeoUtils.bearingDegrees(fromLat, fromLon, engine.destLat, engine.destLon),
        etaSec: Double = distM / engine.speedMPerSec
    ) {
        if (!roadEmergency) navMap.showDirectLine(fromLat, fromLon, engine.destLat, engine.destLon, "#FF3D00", floatArrayOf(26f, 16f))
        if (!engine.rerouting) b.tvNavInstruction.text = NavText.emergencyInstruction(bearingDeg, distM)   // keep "Recalculating…" on screen
        // The route's own speed already reflects the emergency speed baked in by DirectLineRouteProvider
        updateDistanceEta(distM, etaSec)
    }

    /** Turns the map to [bearing]; the arrow follows it only when the phone has no compass of its own. */
    private fun face(bearing: Double) {
        navMap.faceHeading(bearing)
        if (!hasCompass) navMap.setFacing(bearing.toFloat())
    }

    private fun showMessage(msg: String, long: Boolean = false) = showTopMessage(b.root, msg, long)

    /** One line every 2 s: the logs are read off the phone after a walk, with no screen to match them to. */
    private fun logCompass(deg: Float) {
        val now = System.currentTimeMillis()
        if (now - lastCompassLogAt < 2_000L) return
        lastCompassLogAt = now
        Log.d(TAG, "compass ${deg.toInt()} deg")
    }

    private fun triggerReroute() {
        Log.d(TAG, "reroute started, emergency=$isEmergency")
        val (toLat, toLon) = engine.rerouteStarted(System.currentTimeMillis())
        b.tvNavInstruction.text = "Recalculating route…"
        b.tvNavStatus.text = "Off route — finding new path"
        val fromLat = engine.lat
        val fromLon = engine.lon
        lifecycleScope.launch {
            // an emergency trip is rerouted on the rule-free roads, not the normal ones
            val newRoute = if (isEmergency) routing.emergencyRoute(fromLat, fromLon, toLat, toLon)
                           else routing.getRoute(fromLat, fromLon, toLat, toLon)
            val now = System.currentTimeMillis()
            Log.d(TAG, if (newRoute != null) "reroute ok, ${newRoute.points.size} points, source=${newRoute.source}" else "reroute failed")
            if (newRoute != null) {
                val leftWalking = engine.rerouteSucceeded(
                    newRoute.points, newRoute.distanceM, newRoute.durationSec, toLat, toLon, now)
                if (leftWalking) navMap.clearDirectLine()   // a fresh road route replaces the dashed walking line
                navMap.dimRoute(false)
                if (isEmergency) {
                    roadEmergency = newRoute.points.size > 2   // outside the bundled map it is only the straight line
                    navMap.clearLines()   // the other kind of line (dashed vs road) would otherwise stay under the new one
                }
                if (isEmergency && !roadEmergency) navMap.showDirectLine(fromLat, fromLon, toLat, toLon, "#FF3D00", floatArrayOf(26f, 16f))
                else navMap.drawRoute(engine.routePoints)
                b.tvNavStatus.text = if (isEmergency) "EMERGENCY — rerouted" else "Responding to incident..."
                showMessage(when {
                    newRoute.isCached -> "Offline — following the saved route"
                    newRoute.source == LocalGraphRouteProvider.SOURCE -> "Offline — route from the built-in road map"
                    else -> "Route recalculated"
                })
            } else {
                engine.rerouteFailed(now)
                b.tvNavInstruction.text = "Re-route failed — continue manually (retrying in " +
                    "${engine.retryInSec(now)}s)"
            }
        }
    }

    private fun updateDistanceEta(distM: Double, etaSec: Double) {
        val f = NavText.figures(distM, etaSec)
        b.tvDistanceValue.text = f.distance
        b.tvDistanceUnit.text  = f.unit
        b.tvEtaValue.text      = f.eta
    }

    private fun stopLocationUpdates() {
        try { fused.removeLocationUpdates(locationCallback) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        b.navMapView.onResume()
        hasCompass = compass.start(engine.lat, engine.lon)
        // Coming back from Settings after toggling Location — proceed if it's on now,
        // ask again if it's still off.
        ensureLocationReady()
    }
    override fun onPause()  { super.onPause();  b.navMapView.onPause(); compass.stop() }
    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        liveDestSubscription?.cancel()
    }
}

/**
 * Intent.getParcelableExtra(key, Class) is only available from API 33 — androidx.core's
 * IntentCompat equivalent needs core 1.13+, and this project is on 1.9.0, so this small
 * version-branching wrapper (the same pattern IntentCompat itself uses internally) covers
 * minSdk 21 without bumping a shared dependency for one call site.
 */
@Suppress("DEPRECATION")
private fun <T : Parcelable> Intent.getParcelableExtraCompat(key: String, clazz: Class<T>): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, clazz)
    } else {
        getParcelableExtra(key)
    }

