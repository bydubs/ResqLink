package com.rescuecircle.ui.admin

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.DashPathEffect
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityAdminNavigationBinding
import com.rescuecircle.model.NavigationRequest
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.utils.GeoUtils
import com.rescuecircle.routing.ReroutePolicy
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.utils.ProximityMode
import com.rescuecircle.utils.nextProximityMode
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class AdminNavigationActivity : LocationAwareAdminActivity(), LocationListener {

    /**
     * How the responder is currently being guided to the destination. Previously two
     * independent booleans (isWalkingMode, isEmergencyDirect) that could — in principle —
     * both be set or neither, with no compiler-enforced meaning. A sealed class makes the
     * three real states explicit and mutually exclusive by construction.
     *
     * Emergency is fixed for the activity's whole lifetime (decided once, from the Intent,
     * in onCreate) and never transitions to/from the other two. RoadRoute and Walking are
     * the two dynamic states a non-emergency trip moves between as GPS fixes come in.
     */
    private sealed class NavMode {
        object RoadRoute : NavMode()
        object Walking   : NavMode()
        object Emergency : NavMode()
    }

    private lateinit var b: ActivityAdminNavigationBinding
    private lateinit var locationManager: LocationManager
    private val routing by lazy { RoutingService.create(applicationContext) }

    private var navMode: NavMode = NavMode.RoadRoute

    // Destination
    private var destLat = 0.0
    private var destLon = 0.0

    // Current admin location
    private var currentLat = 0.0
    private var currentLon = 0.0

    // Route state
    private var routePoints: List<GeoPoint> = emptyList()
    private var routePolyline: Polyline? = null
    private var adminMarker: Marker? = null
    private var destMarker: Marker? = null
    private var currentStepIndex = 0
    private var isRerouting = false
    private var needsInitialReroute = false

    // Walking mode (NavMode.Walking): within WALKING_MODE_ENTER_M of the destination, drop the
    // road route and show a live dashed line straight to the point instead (road routing
    // rarely reaches the exact door/spot). WALKING_MODE_EXIT_M gives hysteresis so it doesn't
    // flap at the edge.
    private var walkingLine: Polyline? = null

    // Tracking already requested and confirmed this permission before Navigation can ever be
    // reached (Respond Now requires hasAdminFix), so this screen only needs the lighter
    // Location-services check, not the full runtime-permission request.
    override val requestsRuntimePermission = false
    override val locationOffMessage = "Turn on Location to keep tracking your position while navigating."

    // Incident to mark done
    private var incidentDocId = ""
    private var incidentIsSos = false
    @Volatile private var markingDone = false

    // Reporter (Point B) — followed live so the route keeps ending on their real position
    private var reporterUserId = ""
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var liveDestSubscription: Subscription? = null
    private val incidentRef get() = Report.reference(incidentDocId, incidentIsSos)

    // Original route's average speed, used to convert remaining distance into an ETA.
    private var routeSpeedMPerSec = 10.0 / 1.0 // overwritten once real distance/duration are known

    // Throttle for writing the responder's live position back to the incident doc.
    private var lastResponderWriteMs = 0L
    private var lastResponderWriteLat = 0.0
    private var lastResponderWriteLon = 0.0
    private val RESPONDER_WRITE_MIN_MOVE_M = 20.0
    private val RESPONDER_WRITE_MIN_INTERVAL_MS = 10_000L

    // When to reroute (off-route confirmation, cooldown/backoff, destination drift) — see ReroutePolicy.
    private val reroutePolicy = ReroutePolicy()
    // The destination the current route was calculated for. The live destination is compared with
    // this (not with its previous position), so a slow drift still ends in a reroute.
    private var routeDestLat = 0.0
    private var routeDestLon = 0.0
    private val ARRIVAL_THRESHOLD_M = 8.0
    private val WALKING_MODE_ENTER_M = com.rescuecircle.utils.WALK_MODE_ENTER_M
    private val WALKING_MODE_EXIT_M = 30.0
    private val WALKING_SPEED_M_PER_SEC = 1.4 // ~5 km/h on foot
    private val MIN_FIX_ACCURACY_M = 50.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = getExternalFilesDir(null)
            osmdroidTileCache = java.io.File(getExternalFilesDir(null), "osmdroid")
        }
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
        incidentIsSos = request.isSos
        reporterUserId = request.userId
        val isEmergencyDirect = request.isEmergencyDirect
        if (isEmergencyDirect) navMode = NavMode.Emergency

        destLat    = request.destLat
        destLon    = request.destLon
        routeDestLat = destLat
        routeDestLon = destLon
        currentLat = request.adminLat
        currentLon = request.adminLon
        val distanceM   = request.distanceM
        val durationSec = request.durationSec

        if (distanceM > 0.0 && durationSec > 0.0) {
            routeSpeedMPerSec = distanceM / durationSec
        }

        if (request.routePoints.size >= 2) {
            routePoints = request.routePoints.map { GeoPoint(it.first, it.second) }
        }

        setupMap()
        updateDistanceEta(distanceM, durationSec)
        if (isEmergencyDirect) {
            b.tvNavInstruction.text = "🚨 EMERGENCY — Direct path, not a road route"
            b.tvNavStatus.text = "🚨 Deviate from traffic rules only where legally permitted"
            // Show the dashed line immediately instead of the two-point "road" polyline
            // drawRoute() would otherwise draw as a plain solid line.
            updateEmergencyDirectMode(GeoPoint(currentLat, currentLon), distanceM)
        } else {
            drawRoute()
            b.tvNavInstruction.text = "Follow the route to incident"
        }
        b.tvNavDestination.text = "${"%.4f".format(destLat)}, ${"%.4f".format(destLon)}"

        b.btnCloseNav.setOnClickListener { finish() }

        b.btnMarkDoneNav.setOnClickListener { markDoneAndClose() }

        // No usable start point or no route was handed in — recompute as soon as the
        // first real GPS fix comes in (never route from a 0,0 placeholder). Not applicable
        // in emergency mode: there's no road route to (re)fetch, the direct line always works.
        needsInitialReroute = !isEmergencyDirect &&
            ((currentLat == 0.0 && currentLon == 0.0) || routePoints.isEmpty())

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        ensureLocationReady()
        startLiveDestinationListener()
    }

    /** Location is ready (services on; permission already granted before this screen exists). */
    override fun onLocationReady() {
        startLocationUpdates()
    }

    /**
     * Follow the reporter's live location (Point B) so the destination — and the drawn
     * route — keep tracking them if they move, instead of freezing at the coordinates
     * captured when "Respond Now" was tapped.
     */
    private fun startLiveDestinationListener() {
        if (reporterUserId.isBlank()) return
        liveDestSubscription = repository.observeLiveLocation(
            reporterUserId,
            onError = { e -> android.util.Log.w("AdminNav", "Live destination error: ${e.message}") }
        ) { loc ->
                val lat = loc.latitude
                val lon = loc.longitude

                destLat = lat; destLon = lon
                destMarker?.position = GeoPoint(destLat, destLon)
                b.navMapView.invalidate()
                b.tvNavDestination.text = "${"%.4f".format(destLat)}, ${"%.4f".format(destLon)}"

                // Emergency mode needs no reroute call — the dashed line reads destLat/destLon
                // fresh on every GPS fix, so it already follows the moving destination.
                if (navMode !is NavMode.Emergency && !isRerouting &&
                    reroutePolicy.checkDestinationDrift(
                        distanceBetween(routeDestLat, routeDestLon, destLat, destLon),
                        System.currentTimeMillis())) {
                    triggerReroute()
                }
            }
    }

    private fun markDoneAndClose() {
        if (incidentDocId.isBlank()) { finish(); return }
        b.btnMarkDoneNav.isEnabled = false
        markingDone = true   // stop responder position writes from racing the completion
        lifecycleScope.launch {
            try {
                repository.markCompleted(incidentRef)
                // A Toast outlives the screen, which closes just below
                Toast.makeText(this@AdminNavigationActivity, "✅ Incident marked as done", Toast.LENGTH_SHORT).show()
                stopLocationUpdates()
                liveDestSubscription?.cancel()
                finish()
            } catch (e: Exception) {
                markingDone = false
                b.btnMarkDoneNav.isEnabled = true
                showMessage("Failed: ${e.message}")
            }
        }
    }

    private fun setupMap() {
        b.navMapView.setTileSource(TileSourceFactory.MAPNIK)
        b.navMapView.setMultiTouchControls(true)
        b.navMapView.controller.setZoom(17.0)
        b.navMapView.controller.setCenter(GeoPoint(currentLat, currentLon))

        // Destination marker
        destMarker = Marker(b.navMapView).apply {
            position = GeoPoint(destLat, destLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "Incident"
        }
        b.navMapView.overlays.add(destMarker)

        // Admin/self marker
        adminMarker = Marker(b.navMapView).apply {
            position = GeoPoint(currentLat, currentLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "You"
        }
        b.navMapView.overlays.add(adminMarker)
    }

    private fun drawRoute() {
        // Remove old polyline
        routePolyline?.let { b.navMapView.overlays.remove(it) }
        if (routePoints.isEmpty()) return

        routePolyline = Polyline(b.navMapView).apply {
            setPoints(routePoints)
            outlinePaint.color       = Color.parseColor("#FF1744")
            outlinePaint.strokeWidth = 12f
            outlinePaint.alpha       = 220
        }
        b.navMapView.overlays.add(0, routePolyline!!)
        b.navMapView.invalidate()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 3000L, 5f, this)
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER, 5000L, 10f, this)
        } catch (_: Exception) {}
    }

    override fun onLocationChanged(location: Location) {
        // Coarse NETWORK_PROVIDER fixes cause false "off route" triggers — skip them.
        if (location.hasAccuracy() && location.accuracy > MIN_FIX_ACCURACY_M) return

        currentLat = location.latitude
        currentLon = location.longitude
        val current = GeoPoint(currentLat, currentLon)

        // Move admin marker
        adminMarker?.position = current
        // Follow-me camera
        b.navMapView.controller.animateTo(current)
        b.navMapView.invalidate()

        writeResponderPositionIfDue()

        if (needsInitialReroute && !isRerouting) {
            needsInitialReroute = false
            triggerReroute()
            return
        }

        val distToDest = distanceBetween(currentLat, currentLon, destLat, destLon)

        // Check arrival
        if (distToDest <= ARRIVAL_THRESHOLD_M) {
            if (navMode is NavMode.Emergency) {
                // Direct-line emergency route: nothing further to follow, stop as before
                b.tvNavInstruction.text = "✅ Arrived at incident!"
                b.tvNavStatus.text = "🚨 On scene"
                updateDistanceEta(0.0, 0.0)
                stopLocationUpdates()
                return
            }
            // Arrived (0 m): stay in walk mode so the dashed line and status remain, and keep
            // location updates running so the responder's position (and the line) stay live if
            // they move around the scene or the reporter does.
            updateWalkingMode(current, distToDest)
            b.tvNavInstruction.text = "✅ Arrived at incident!"
            b.tvNavStatus.text = "🚶 Walking mode — on scene"
            updateDistanceEta(0.0, 0.0)
            return
        }

        // Emergency mode: no road route was ever fetched, so there's nothing to reroute onto
        // or drift off of — just keep the direct line current for the whole trip.
        if (navMode is NavMode.Emergency) {
            updateEmergencyDirectMode(current, distToDest)
            return
        }

        // Close enough that road routing no longer helps (last stretch, building entrance,
        // path off-road, etc.) — switch to a live dashed line straight to the point instead.
        // Hysteresis (enter at WALKING_MODE_ENTER_M, only exit past WALKING_MODE_EXIT_M) stops
        // it flapping at the boundary — see ProximityMode/nextProximityMode (unit-tested).
        val previousProximity = if (navMode is NavMode.Walking) ProximityMode.WALKING else ProximityMode.ROAD_ROUTE
        val nextProximity = nextProximityMode(
            previousProximity, distToDest, WALKING_MODE_ENTER_M, WALKING_MODE_EXIT_M)
        if (nextProximity == ProximityMode.WALKING) {
            updateWalkingMode(current, distToDest)
            return
        }
        exitWalkingMode()

        // Check if off-route → re-route
        if (!isRerouting && routePoints.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val offRoute = reroutePolicy.checkOffRoute(
                distanceToRoute(currentLat, currentLon),
                if (location.hasAccuracy()) location.accuracy else null, now)
            // Also catches a destination that moved while no live update came in
            val destMoved = reroutePolicy.checkDestinationDrift(
                distanceBetween(routeDestLat, routeDestLon, destLat, destLon), now)
            if (offRoute || destMoved) triggerReroute()
        }

        // Advance step instruction: find closest point on route ahead
        updateInstruction(current)

        // Update distance/ETA using the actual route path (nearest point → end), not a
        // straight line, and derive ETA from the route's own average speed.
        val remaining = remainingRouteDistance(current)
        val etaSec = remaining / routeSpeedMPerSec
        updateDistanceEta(remaining, etaSec)
    }

    /** Distance along the route from the nearest route point ahead of [current] to its end. */
    private fun remainingRouteDistance(current: GeoPoint): Double {
        if (routePoints.isEmpty()) {
            return distanceBetween(current.latitude, current.longitude, destLat, destLon)
        }
        var minDist = Double.MAX_VALUE
        var nearestIdx = 0
        routePoints.forEachIndexed { idx, pt ->
            val d = distanceBetween(current.latitude, current.longitude, pt.latitude, pt.longitude)
            if (d < minDist) { minDist = d; nearestIdx = idx }
        }
        var total = distanceBetween(current.latitude, current.longitude,
            routePoints[nearestIdx].latitude, routePoints[nearestIdx].longitude)
        for (i in nearestIdx until routePoints.size - 1) {
            total += distanceBetween(
                routePoints[i].latitude, routePoints[i].longitude,
                routePoints[i + 1].latitude, routePoints[i + 1].longitude
            )
        }
        return total
    }

    /** Periodically push the responder's live position so the reporter's app shows real movement. */
    private fun writeResponderPositionIfDue() {
        if (incidentDocId.isBlank() || markingDone) return
        val now = System.currentTimeMillis()
        val moved = distanceBetween(lastResponderWriteLat, lastResponderWriteLon, currentLat, currentLon)
        if (lastResponderWriteMs != 0L &&
            now - lastResponderWriteMs < RESPONDER_WRITE_MIN_INTERVAL_MS &&
            moved < RESPONDER_WRITE_MIN_MOVE_M) return

        lastResponderWriteMs = now
        lastResponderWriteLat = currentLat
        lastResponderWriteLon = currentLon

        lifecycleScope.launch {
            try { repository.updateResponderPosition(incidentRef, currentLat, currentLon) }
            catch (e: Exception) { android.util.Log.w("AdminNav", "responder pos write failed: ${e.message}") }
        }
    }

    private fun updateInstruction(current: GeoPoint) {
        if (routePoints.isEmpty()) return
        // Find nearest route point
        var minDist = Double.MAX_VALUE
        var nearestIdx = 0
        routePoints.forEachIndexed { idx, pt ->
            val d = distanceBetween(current.latitude, current.longitude, pt.latitude, pt.longitude)
            if (d < minDist) { minDist = d; nearestIdx = idx }
        }
        // Look ahead 5 points for direction hint
        val lookAhead = minOf(nearestIdx + 5, routePoints.size - 1)
        if (lookAhead > nearestIdx) {
            val next = routePoints[lookAhead]
            val bearing = GeoUtils.bearingDegrees(current.latitude, current.longitude,
                next.latitude, next.longitude)
            val distToNext = distanceBetween(current.latitude, current.longitude,
                next.latitude, next.longitude)
            b.tvNavInstruction.text = "${GeoUtils.compassDirection(bearing)} (${distToNext.toInt()}m)"
        }
    }

    /** Draws (replacing any previous instance) a live dashed line from [current] straight to the destination. */
    private fun drawDirectLine(current: GeoPoint, existing: Polyline?, colorHex: String, dash: FloatArray): Polyline {
        existing?.let { b.navMapView.overlays.remove(it) }
        val line = Polyline(b.navMapView).apply {
            setPoints(listOf(current, GeoPoint(destLat, destLon)))
            outlinePaint.color = Color.parseColor(colorHex)
            outlinePaint.strokeWidth = 9f
            outlinePaint.pathEffect = DashPathEffect(dash, 0f)
        }
        b.navMapView.overlays.add(line)
        return line
    }

    /**
     * Walking mode: draw a live dashed straight line from the responder to the exact
     * destination and re-point it on every fix, so a direction change is reflected on the
     * very next update and the responder always has a fresh line to follow.
     */
    private fun updateWalkingMode(current: GeoPoint, distToDest: Double) {
        if (navMode !is NavMode.Walking) {
            navMode = NavMode.Walking
            b.tvNavStatus.text = "🚶 Walking mode — close to incident"
            showMessage("🚶 Walking mode — follow the dashed line")
            // Dim the road route since we've left it for a direct line the rest of the way.
            routePolyline?.outlinePaint?.alpha = 70
            b.navMapView.invalidate()
        }

        walkingLine = drawDirectLine(current, walkingLine, "#00C853", floatArrayOf(22f, 16f))
        b.navMapView.invalidate()

        // Direction to the point, recalculated every fix — if you turn, the next update
        // reflects the new bearing immediately and you keep following that new heading.
        val bearing = GeoUtils.bearingDegrees(current.latitude, current.longitude, destLat, destLon)
        b.tvNavInstruction.text = "🚶 ${GeoUtils.compassDirection(bearing)} — ${distToDest.toInt()}m to go"
        updateDistanceEta(distToDest, distToDest / WALKING_SPEED_M_PER_SEC)
    }

    /**
     * Emergency mode: the whole trip is a live dashed line straight to the destination —
     * there is no road route to follow at all. Direction and distance recalculate on every
     * fix, so a change of direction is reflected on the very next update.
     */
    private fun updateEmergencyDirectMode(current: GeoPoint, distToDest: Double) {
        walkingLine = drawDirectLine(current, walkingLine, "#FF3D00", floatArrayOf(26f, 16f))
        b.navMapView.invalidate()

        val bearing = GeoUtils.bearingDegrees(current.latitude, current.longitude, destLat, destLon)
        b.tvNavInstruction.text = "🚨 ${GeoUtils.compassDirection(bearing)} — ${distToDest.toInt()}m to go"
        // routeSpeedMPerSec already reflects the emergency speed baked in by
        // DirectLineRouteProvider's distanceM/durationSec.
        updateDistanceEta(distToDest, distToDest / routeSpeedMPerSec)
    }

    private fun exitWalkingMode() {
        if (navMode !is NavMode.Walking) return
        navMode = NavMode.RoadRoute
        walkingLine?.let { b.navMapView.overlays.remove(it) }
        walkingLine = null
        routePolyline?.outlinePaint?.alpha = 220
        b.navMapView.invalidate()
    }

    private fun showMessage(msg: String, long: Boolean = false) = showTopMessage(b.root, msg, long)

    private fun triggerReroute() {
        isRerouting = true
        reroutePolicy.started(System.currentTimeMillis())
        b.tvNavInstruction.text = "⟳ Recalculating route…"
        b.tvNavStatus.text = "🚨 Off route — finding new path"
        // The destination this route is for, even if the live destination moves while it loads
        val toLat = destLat
        val toLon = destLon
        lifecycleScope.launch {
            val newRoute = routing.getRoute(currentLat, currentLon, toLat, toLon)
            reroutePolicy.finished(newRoute != null, System.currentTimeMillis())
            if (newRoute != null) {
                routeDestLat = toLat
                routeDestLon = toLon
                routePoints = newRoute.points.map { GeoPoint(it.first, it.second) }
                if (newRoute.distanceM > 0.0 && newRoute.durationSec > 0.0) {
                    routeSpeedMPerSec = newRoute.distanceM / newRoute.durationSec
                }
                exitWalkingMode() // a fresh road route replaces any dashed walking line
                drawRoute()
                currentStepIndex = 0
                b.tvNavStatus.text = "🚨 Responding to incident..."
                showMessage(if (newRoute.isCached) "Offline — following the saved route" else "Route recalculated")
            } else {
                b.tvNavInstruction.text = "⚠️ Re-route failed — continue manually (retrying in " +
                    "${reroutePolicy.waitSeconds(System.currentTimeMillis())}s)"
            }
            isRerouting = false
        }
    }

    private fun updateDistanceEta(distM: Double, etaSec: Double) {
        if (distM == 0.0) {
            b.tvDistanceValue.text = "0"
            b.tvDistanceUnit.text  = "m"
            b.tvEtaValue.text      = "0m"
            return
        }
        if (distM >= 1000) {
            b.tvDistanceValue.text = "${"%.1f".format(distM / 1000)}"
            b.tvDistanceUnit.text  = "km"
        } else {
            b.tvDistanceValue.text = "${distM.toInt()}"
            b.tvDistanceUnit.text  = "m"
        }
        val mins = (etaSec / 60).toInt().coerceAtLeast(1)
        b.tvEtaValue.text = "${mins}m"
    }

    // ── Geometry helpers ─────────────────────────────────────────────────────
    // Pure math lives in GeoUtils (unit-tested); this Activity only wires it to route state.

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        GeoUtils.distanceMeters(lat1, lon1, lat2, lon2)

    private fun distanceToRoute(lat: Double, lon: Double): Double {
        if (routePoints.size < 2) return 0.0
        var minDist = Double.MAX_VALUE
        for (i in 0 until routePoints.size - 1) {
            val d = GeoUtils.pointToSegmentDistanceMeters(
                lat, lon,
                routePoints[i].latitude,     routePoints[i].longitude,
                routePoints[i+1].latitude,   routePoints[i+1].longitude
            )
            if (d < minDist) minDist = d
        }
        return minDist
    }

    private fun stopLocationUpdates() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        b.navMapView.onResume()
        // Coming back from Settings after toggling Location — proceed if it's on now,
        // ask again if it's still off.
        if (::locationManager.isInitialized) ensureLocationReady()
    }
    override fun onPause()  { super.onPause();  b.navMapView.onPause() }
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

