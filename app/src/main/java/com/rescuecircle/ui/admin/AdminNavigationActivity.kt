package com.rescuecircle.ui.admin

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.DashPathEffect
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.databinding.ActivityAdminNavigationBinding
import com.rescuecircle.utils.OpenRouteServiceHelper
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class AdminNavigationActivity : AppCompatActivity(), LocationListener {

    private lateinit var b: ActivityAdminNavigationBinding
    private lateinit var locationManager: LocationManager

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

    // Walking mode: within WALKING_MODE_ENTER_M of the destination, drop the road route and
    // show a live dashed line straight to the point instead (road routing rarely reaches the
    // exact door/spot). WALKING_MODE_EXIT_M gives hysteresis so it doesn't flap at the edge.
    private var isWalkingMode = false
    private var walkingLine: Polyline? = null
    private var locationOffDialogShowing = false

    // Incident to mark done
    private var incidentDocId = ""
    private var incidentIsSos = false

    // Emergency mode: the admin picked the direct/no-traffic-rules route in Tracking. There
    // is no road route at all here — the whole trip is a live dashed line, not just the
    // last 30m like normal walking mode.
    private var isEmergencyDirect = false

    // Reporter (Point B) — followed live so the route keeps ending on their real position
    private var reporterUserId = ""
    private var liveDestListener: ListenerRegistration? = null

    // Original route's average speed, used to convert remaining distance into an ETA.
    private var routeSpeedMPerSec = 10.0 / 1.0 // overwritten once real distance/duration are known

    // Throttle for writing the responder's live position back to the incident doc.
    private var lastResponderWriteMs = 0L
    private var lastResponderWriteLat = 0.0
    private var lastResponderWriteLon = 0.0
    private val RESPONDER_WRITE_MIN_MOVE_M = 20.0
    private val RESPONDER_WRITE_MIN_INTERVAL_MS = 10_000L

    private val REROUTE_THRESHOLD_M = 50.0
    private val ARRIVAL_THRESHOLD_M = 8.0
    private val WALKING_MODE_ENTER_M = 15.0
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

        incidentDocId = intent.getStringExtra("docId") ?: ""
        incidentIsSos = intent.getBooleanExtra("isSos", false)
        reporterUserId = intent.getStringExtra("userId") ?: ""
        isEmergencyDirect = intent.getBooleanExtra("isEmergencyDirect", false)

        destLat    = intent.getDoubleExtra("destLat",   0.0)
        destLon    = intent.getDoubleExtra("destLon",   0.0)
        currentLat = intent.getDoubleExtra("adminLat",  0.0)
        currentLon = intent.getDoubleExtra("adminLon",  0.0)
        val distanceM   = intent.getDoubleExtra("distanceM",   0.0)
        val durationSec = intent.getDoubleExtra("durationSec", 0.0)
        val flatPoints  = intent.getDoubleArrayExtra("routePoints")

        if (distanceM > 0.0 && durationSec > 0.0) {
            routeSpeedMPerSec = distanceM / durationSec
        }

        // Restore route points from flat array
        if (flatPoints != null && flatPoints.size >= 4) {
            val pts = mutableListOf<GeoPoint>()
            var i = 0
            while (i + 1 < flatPoints.size) {
                pts.add(GeoPoint(flatPoints[i], flatPoints[i + 1]))
                i += 2
            }
            routePoints = pts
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

        b.btnMarkDoneNav.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Mark as Done?")
                .setMessage("Confirm that this incident has been resolved.")
                .setPositiveButton("✅ Done") { _, _ -> markDoneAndClose() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // No usable start point or no route was handed in — recompute as soon as the
        // first real GPS fix comes in (never route from a 0,0 placeholder). Not applicable
        // in emergency mode: there's no road route to (re)fetch, the direct line always works.
        needsInitialReroute = !isEmergencyDirect &&
            ((currentLat == 0.0 && currentLon == 0.0) || routePoints.isEmpty())

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        ensureLocationEnabledThenTrack()
        startLiveDestinationListener()
    }

    /**
     * Device Location can be switched off at any time while navigating. Ask again every time
     * it's off (checked here and on every resume); proceed with live tracking as soon as it's on.
     */
    private fun ensureLocationEnabledThenTrack() {
        if (isLocationServicesEnabled()) {
            startLocationUpdates()
        } else {
            promptEnableLocationServices()
        }
    }

    private fun isLocationServicesEnabled(): Boolean = LocationManagerCompat.isLocationEnabled(locationManager)

    private fun promptEnableLocationServices() {
        if (locationOffDialogShowing) return
        locationOffDialogShowing = true
        AlertDialog.Builder(this)
            .setTitle("Location Is Off")
            .setMessage("Turn on Location to keep tracking your position while navigating.")
            .setCancelable(false)
            .setPositiveButton("Turn On") { _, _ ->
                locationOffDialogShowing = false
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .setNegativeButton("Not Now") { _, _ -> locationOffDialogShowing = false }
            .show()
    }

    /**
     * Follow the reporter's live location (Point B) so the destination — and the drawn
     * route — keep tracking them if they move, instead of freezing at the coordinates
     * captured when "Respond Now" was tapped.
     */
    private fun startLiveDestinationListener() {
        if (reporterUserId.isBlank()) return
        liveDestListener = FirebaseFirestore.getInstance()
            .collection("live_locations").document(reporterUserId)
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val lat = snap.getDouble("latitude")  ?: return@addSnapshotListener
                val lon = snap.getDouble("longitude") ?: return@addSnapshotListener

                val moved = if (destLat != 0.0 || destLon != 0.0)
                    distanceBetween(destLat, destLon, lat, lon) else Double.MAX_VALUE
                destLat = lat; destLon = lon
                destMarker?.position = GeoPoint(destLat, destLon)
                b.navMapView.invalidate()
                b.tvNavDestination.text = "${"%.4f".format(destLat)}, ${"%.4f".format(destLon)}"

                // Emergency mode needs no reroute call — the dashed line reads destLat/destLon
                // fresh on every GPS fix, so it already follows the moving destination.
                if (!isEmergencyDirect && !isRerouting && moved > 30.0) {
                    triggerReroute()
                }
            }
    }

    private fun markDoneAndClose() {
        if (incidentDocId.isBlank()) { finish(); return }
        val collection = if (incidentIsSos) "sos_requests" else "reports"
        val db = FirebaseFirestore.getInstance()
        b.btnMarkDoneNav.isEnabled = false
        db.collection(collection).document(incidentDocId)
            .update(mapOf(
                "status"        to "completed",
                "responderName" to FieldValue.delete(),
                "responderLat"  to FieldValue.delete(),
                "responderLon"  to FieldValue.delete()
            ))
            .addOnSuccessListener {
                Toast.makeText(this, "✅ Incident marked as done", Toast.LENGTH_SHORT).show()
                stopLocationUpdates()
                liveDestListener?.remove()
                finish()
            }
            .addOnFailureListener { e ->
                b.btnMarkDoneNav.isEnabled = true
                Toast.makeText(this, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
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
            exitWalkingMode()
            b.tvNavInstruction.text = "✅ Arrived at incident!"
            b.tvNavStatus.text = "🚨 On scene"
            updateDistanceEta(0.0, 0.0)
            stopLocationUpdates()
            return
        }

        // Emergency mode: no road route was ever fetched, so there's nothing to reroute onto
        // or drift off of — just keep the direct line current for the whole trip.
        if (isEmergencyDirect) {
            updateEmergencyDirectMode(current, distToDest)
            return
        }

        // Close enough that road routing no longer helps (last stretch, building entrance,
        // path off-road, etc.) — switch to a live dashed line straight to the point instead.
        // Hysteresis (enter at 30m, only exit past 45m) stops it flapping at the boundary.
        val staysInWalkingMode = isWalkingMode && distToDest <= WALKING_MODE_EXIT_M
        if (distToDest <= WALKING_MODE_ENTER_M || staysInWalkingMode) {
            updateWalkingMode(current, distToDest)
            return
        }
        exitWalkingMode()

        // Check if off-route → re-route
        if (!isRerouting && routePoints.isNotEmpty()) {
            val distToRoute = distanceToRoute(currentLat, currentLon)
            if (distToRoute > REROUTE_THRESHOLD_M) {
                triggerReroute()
            }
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
        if (incidentDocId.isBlank()) return
        val now = System.currentTimeMillis()
        val moved = distanceBetween(lastResponderWriteLat, lastResponderWriteLon, currentLat, currentLon)
        if (lastResponderWriteMs != 0L &&
            now - lastResponderWriteMs < RESPONDER_WRITE_MIN_INTERVAL_MS &&
            moved < RESPONDER_WRITE_MIN_MOVE_M) return

        lastResponderWriteMs = now
        lastResponderWriteLat = currentLat
        lastResponderWriteLon = currentLon

        val collection = if (incidentIsSos) "sos_requests" else "reports"
        FirebaseFirestore.getInstance()
            .collection(collection).document(incidentDocId)
            .update(mapOf(
                "responderLat" to currentLat,
                "responderLon" to currentLon
            ))
            .addOnFailureListener { e -> android.util.Log.w("AdminNav", "responder pos write failed: ${e.message}") }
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
            val bearing = bearingBetween(current.latitude, current.longitude,
                next.latitude, next.longitude)
            val distToNext = distanceBetween(current.latitude, current.longitude,
                next.latitude, next.longitude)
            b.tvNavInstruction.text = "${compassDirection(bearing)} (${distToNext.toInt()}m)"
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
        if (!isWalkingMode) {
            isWalkingMode = true
            b.tvNavStatus.text = "🚶 Walking mode — close to incident"
            Toast.makeText(this, "🚶 Walking mode — follow the dashed line", Toast.LENGTH_SHORT).show()
            // Dim the road route since we've left it for a direct line the rest of the way.
            routePolyline?.outlinePaint?.alpha = 70
            b.navMapView.invalidate()
        }

        walkingLine = drawDirectLine(current, walkingLine, "#00C853", floatArrayOf(22f, 16f))
        b.navMapView.invalidate()

        // Direction to the point, recalculated every fix — if you turn, the next update
        // reflects the new bearing immediately and you keep following that new heading.
        val bearing = bearingBetween(current.latitude, current.longitude, destLat, destLon)
        b.tvNavInstruction.text = "🚶 ${compassDirection(bearing)} — ${distToDest.toInt()}m to go"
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

        val bearing = bearingBetween(current.latitude, current.longitude, destLat, destLon)
        b.tvNavInstruction.text = "🚨 ${compassDirection(bearing)} — ${distToDest.toInt()}m to go"
        // routeSpeedMPerSec already reflects the emergency speed baked in by
        // OpenRouteServiceHelper.directRoute()'s distanceM/durationSec.
        updateDistanceEta(distToDest, distToDest / routeSpeedMPerSec)
    }

    private fun exitWalkingMode() {
        if (!isWalkingMode) return
        isWalkingMode = false
        walkingLine?.let { b.navMapView.overlays.remove(it) }
        walkingLine = null
        routePolyline?.outlinePaint?.alpha = 220
        b.navMapView.invalidate()
    }

    private fun compassDirection(bearing: Double): String = when {
        bearing < 22.5  || bearing >= 337.5 -> "Head North"
        bearing < 67.5  -> "Head Northeast"
        bearing < 112.5 -> "Head East"
        bearing < 157.5 -> "Head Southeast"
        bearing < 202.5 -> "Head South"
        bearing < 247.5 -> "Head Southwest"
        bearing < 292.5 -> "Head West"
        else            -> "Head Northwest"
    }

    private fun triggerReroute() {
        isRerouting = true
        b.tvNavInstruction.text = "⟳ Recalculating route…"
        b.tvNavStatus.text = "🚨 Off route — finding new path"
        lifecycleScope.launch {
            val newRoute = OpenRouteServiceHelper.getRoute(
                currentLat, currentLon, destLat, destLon, applicationContext)
            if (newRoute != null) {
                routePoints = newRoute.points.map { GeoPoint(it.first, it.second) }
                if (newRoute.distanceM > 0.0 && newRoute.durationSec > 0.0) {
                    routeSpeedMPerSec = newRoute.distanceM / newRoute.durationSec
                }
                exitWalkingMode() // a fresh road route replaces any dashed walking line
                drawRoute()
                currentStepIndex = 0
                b.tvNavStatus.text = "🚨 Responding to incident..."
                Toast.makeText(this@AdminNavigationActivity,
                    "Route recalculated", Toast.LENGTH_SHORT).show()
            } else {
                b.tvNavInstruction.text = "⚠️ Re-route failed — continue manually"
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

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = floatArrayOf(0f)
        Location.distanceBetween(lat1, lon1, lat2, lon2, r)
        return r[0].toDouble()
    }

    private fun distanceToRoute(lat: Double, lon: Double): Double {
        if (routePoints.size < 2) return 0.0
        var minDist = Double.MAX_VALUE
        for (i in 0 until routePoints.size - 1) {
            val d = pointToSegmentDistance(
                lat, lon,
                routePoints[i].latitude,     routePoints[i].longitude,
                routePoints[i+1].latitude,   routePoints[i+1].longitude
            )
            if (d < minDist) minDist = d
        }
        return minDist
    }

    private fun pointToSegmentDistance(
        px: Double, py: Double,
        ax: Double, ay: Double,
        bx: Double, by: Double
    ): Double {
        val dx = bx - ax; val dy = by - ay
        if (dx == 0.0 && dy == 0.0) return distanceBetween(px, py, ax, ay)
        val t = ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)
        val tc = t.coerceIn(0.0, 1.0)
        return distanceBetween(px, py, ax + tc * dx, ay + tc * dy)
    }

    private fun bearingBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = Math.toRadians(lon2 - lon1)
        val lat1R = Math.toRadians(lat1); val lat2R = Math.toRadians(lat2)
        val y = Math.sin(dLon) * Math.cos(lat2R)
        val x = Math.cos(lat1R) * Math.sin(lat2R) - Math.sin(lat1R) * Math.cos(lat2R) * Math.cos(dLon)
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }

    private fun stopLocationUpdates() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        b.navMapView.onResume()
        // Coming back from Settings after toggling Location — proceed if it's on now,
        // ask again if it's still off.
        if (::locationManager.isInitialized) ensureLocationEnabledThenTrack()
    }
    override fun onPause()  { super.onPause();  b.navMapView.onPause() }
    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        liveDestListener?.remove()
    }
}

