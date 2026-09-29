package com.rescuecircle.ui.admin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminTrackingBinding
import com.rescuecircle.utils.OpenRouteServiceHelper
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.*

class AdminTrackingActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminTrackingBinding

    companion object {
        private const val LOCATION_PERM_CODE = 5501
    }

    // Loaded incident list (reports + sos)
    private data class IncidentItem(
        val docId:        String,
        val userName:     String,
        val address:      String,
        val type:         String,
        val unit:         String,
        val victimName:   String,
        val victimContact:String,
        val description:  String,
        val lat:          Double,
        val lon:          Double,
        val timestamp:    Long,
        val isSos:        Boolean = false
    )
    private val incidents = mutableListOf<IncidentItem>()
    private var selectedIdx = 0

    // Destination from selected incident. 0,0 means "no fix yet" — never route to it.
    private var destLat = 0.0
    private var destLon = 0.0

    // Admin's current GPS location. 0,0 means "no fix yet" — never route from it.
    private var adminLat = 0.0
    private var adminLon = 0.0
    private var hasAdminFix = false

    private var adminMarker: Marker? = null
    private var destMarker:  Marker? = null

    private var mainPolyline:      Polyline? = null
    private var altPolyline:       Polyline? = null
    private var emergencyPolyline: Polyline? = null
    private var mainRouteResult:      OpenRouteServiceHelper.RouteResult? = null
    private var altRouteResult:       OpenRouteServiceHelper.RouteResult? = null
    private var emergencyRouteResult: OpenRouteServiceHelper.RouteResult? = null

    private enum class RouteMode { MAIN, ALT, EMERGENCY }
    private var routeMode = RouteMode.MAIN
    private var isFetchingRoute = false

    // The incident + reporter currently shown, so a stale live_locations callback from a
    // previously selected incident can never overwrite the current destination.
    private var liveListenerDocId: String? = null
    private var liveListenerUserId: String? = null

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var adminLocationCallback: LocationCallback
    private var liveLocationListener: ListenerRegistration? = null
    private var adminUpdatesStarted = false
    private var locationOffDialogShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = getExternalFilesDir(null)
            osmdroidTileCache = java.io.File(getExternalFilesDir(null), "osmdroid")
        }
        b = ActivityAdminTrackingBinding.inflate(layoutInflater)
        setContentView(b.root)

        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        setupMap()
        setupButtons()
        setupBottomNav()
        ensureLocationPermissionThenStart()
        // Clear placeholders immediately so "Jessica Smith" never shows
        clearDetailCard()
    }

    /**
     * The admin flow (Login → AdminDashboard → Tracking) never passes through MainActivity,
     * which is the only place that used to request ACCESS_FINE_LOCATION. Without this, the
     * admin's GPS never becomes available and routing is permanently blocked. Request it here.
     *
     * Two independent gates must both be satisfied before GPS starts:
     *  1. The runtime permission (asked once; Android remembers the answer).
     *  2. The device's Location toggle (can be switched off/on at any time) — re-checked
     *     every time this screen resumes, and the admin is prompted again each time it's off.
     */
    private fun ensureLocationPermissionThenStart() {
        val fineGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!fineGranted) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                LOCATION_PERM_CODE
            )
            return
        }

        if (!isLocationServicesEnabled()) {
            promptEnableLocationServices()
            return
        }

        // Both satisfied — proceed as always.
        if (!adminUpdatesStarted) {
            adminUpdatesStarted = true
            seedLastKnownAdminLocation()
            startAdminLocationUpdates()
        }
    }

    private fun isLocationServicesEnabled(): Boolean {
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    /** Ask the admin to turn Location back on. Shown again every time this screen resumes with it off. */
    private fun promptEnableLocationServices() {
        if (locationOffDialogShowing) return
        locationOffDialogShowing = true
        AlertDialog.Builder(this)
            .setTitle("Location Is Off")
            .setMessage("Turn on Location to see your position and get routes to incidents.")
            .setCancelable(false)
            .setPositiveButton("Turn On") { _, _ ->
                locationOffDialogShowing = false
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .setNegativeButton("Not Now") { _, _ -> locationOffDialogShowing = false }
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != LOCATION_PERM_CODE) return

        val idx = permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val granted = idx >= 0 && grantResults.getOrNull(idx) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            ensureLocationPermissionThenStart()
        } else {
            AlertDialog.Builder(this)
                .setTitle("Location Permission Required")
                .setMessage(
                    "RescueCircle needs your location to show it on the map and calculate " +
                    "routes to incidents. Without it, \"Get Route\" cannot work.\n\n" +
                    "Please grant location permission in App Settings."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    /** Seed adminLat/Lon from the last known fix so "Get Route" isn't blocked on a cold GPS start. */
    @Suppress("MissingPermission")
    private fun seedLastKnownAdminLocation() {
        try {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    adminLat = loc.latitude
                    adminLon = loc.longitude
                    hasAdminFix = true
                    if (adminMarker == null) {
                        adminMarker = Marker(b.trackingMapView).apply {
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            title = "Admin (You)"
                        }
                        b.trackingMapView.overlays.add(adminMarker)
                    }
                    adminMarker?.position = GeoPoint(adminLat, adminLon)
                    adminMarker?.icon = resources.getDrawable(android.R.drawable.ic_menu_mylocation, theme)
                    b.trackingMapView.invalidate()
                }
            }
        } catch (_: Exception) {}
    }

    // ─── Load from Firestore ──────────────────────────────────────────────────

    private fun loadIncidents() {
        // Clear detail card immediately so placeholder "Jessica Smith" never shows
        clearDetailCard()
        b.tvSelectedLabel.text = "SELECTED: —"

        b.tvPicker1Name.text = "Loading…"
        b.tvPicker1Addr.text = ""
        b.pickerItem2.visibility = View.GONE
        b.pickerItem3.visibility = View.GONE
        b.tvNoIncidents.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val db = FirebaseFirestore.getInstance()
                val list = mutableListOf<IncidentItem>()

                // ── 1. SOS FIRST — no orderBy to avoid composite-index requirement ─
                try {
                    val sosSnap = db.collection("sos_requests")
                        .whereEqualTo("status", "pending")
                        .limit(5).get().await()
                    for (doc in sosSnap.documents) list.add(docToIncident(doc, isSos = true))
                } catch (e: Exception) {
                    Log.w("AdminTracking", "SOS query failed: ${e.message}")
                }

                // ── 2. Active reports — separate queries per status to avoid index ��
                for (status in listOf("pending", "responding", "immediate")) {
                    try {
                        val snap = db.collection("reports")
                            .whereEqualTo("status", status)
                            .limit(5).get().await()
                        for (doc in snap.documents) {
                            // avoid duplicates from multiple queries
                            if (list.none { it.docId == doc.id })
                                list.add(docToIncident(doc, isSos = false))
                        }
                    } catch (e: Exception) {
                        Log.w("AdminTracking", "Reports[$status] query failed: ${e.message}")
                    }
                }

                // Sort in memory by timestamp descending and take top 3
                list.sortByDescending { it.timestamp }

                incidents.clear()
                incidents.addAll(list.take(3))

                // ── If a specific doc was passed from dashboard, put it first ──────
                val forcedId = intent.getStringExtra("report_id")
                if (forcedId != null) {
                    val idx = incidents.indexOfFirst { it.docId == forcedId }
                    when {
                        idx > 0 -> { val item = incidents.removeAt(idx); incidents.add(0, item) }
                        idx == -1 -> {
                            // Try reports collection too
                            val repDoc = db.collection("reports").document(forcedId).get().await()
                            if (repDoc.exists()) incidents.add(0, docToIncident(repDoc, isSos = false))
                            else {
                                val sosDoc = db.collection("sos_requests").document(forcedId).get().await()
                                if (sosDoc.exists()) incidents.add(0, docToIncident(sosDoc, isSos = true))
                            }
                        }
                    }
                }

                // Use passed SOS coordinates directly if available (from dashboard tap)
                val sosLat = intent.getDoubleExtra("sos_lat", 0.0)
                val sosLon = intent.getDoubleExtra("sos_lon", 0.0)
                if (sosLat != 0.0 && sosLon != 0.0 && incidents.isNotEmpty()) {
                    val first = incidents[0]
                    if (first.lat == 0.0) {
                        incidents[0] = first.copy(lat = sosLat, lon = sosLon,
                            address = "${"%.4f".format(sosLat)}, ${"%.4f".format(sosLon)}")
                    }
                }

                populatePickers()

            } catch (e: Exception) {
                Log.e("AdminTracking", "loadIncidents failed: ${e.message}")
                b.tvPicker1Name.text = "No active incidents"
                b.tvPicker1Addr.text = ""
                b.tvNoIncidents.visibility = View.VISIBLE
                // Clear placeholder card
                clearDetailCard()
            }
        }
    }

    /** Replace the "Jessica Smith" placeholder with an empty / waiting state */
    private fun clearDetailCard() {
        b.tvSelectedLabel.text = "SELECTED: —"
        b.tvTrackName.text     = "No incident selected"
        b.tvTrackMeta.text     = "Select an active incident above"
        b.tvTrackUnit.text     = "—"
        b.tvTrackEta.text      = "—"
        b.tvTrackDist.text     = "—"
        b.tvIncidentAddress.text = ""
    }

    private fun docToIncident(doc: DocumentSnapshot, isSos: Boolean): IncidentItem {
        val lat = doc.getDouble("latitude") ?: 0.0
        val lon = doc.getDouble("longitude") ?: 0.0
        val userName = doc.getString("userName")?.takeIf { it.isNotBlank() }
            ?: if (isSos) "SOS Alert" else "Unknown User"
        val address = doc.getString("address")?.takeIf { it.isNotBlank() }
            ?: if (lat != 0.0) "${"%.4f".format(lat)}, ${"%.4f".format(lon)}" else "Location unknown"
        val type = if (isSos) "🚨 SOS" else (doc.getString("type")?.replaceFirstChar { it.uppercase() } ?: "Incident")
        val responders = @Suppress("UNCHECKED_CAST")
            (doc.get("responders") as? List<String>)?.joinToString("/")?.takeIf { it.isNotBlank() }
                ?: doc.getString("department") ?: "—"
        return IncidentItem(
            docId         = doc.id,
            userName      = userName,
            address       = address,
            type          = type,
            unit          = responders,
            victimName    = doc.getString("victimName") ?: "",
            victimContact = doc.getString("victimContact") ?: "",
            description   = doc.getString("description") ?: doc.getString("reason") ?: "",
            lat           = lat,
            lon           = lon,
            timestamp     = doc.getLong("timestamp") ?: 0L,
            isSos         = isSos
        )
    }

    private fun populatePickers() {
        val pickers = listOf(
            Triple(b.pickerItem1, b.tvPicker1Name, b.tvPicker1Addr),
            Triple(b.pickerItem2, b.tvPicker2Name, b.tvPicker2Addr),
            Triple(b.pickerItem3, b.tvPicker3Name, b.tvPicker3Addr)
        )

        if (incidents.isEmpty()) {
            b.tvPicker1Name.text = "No active incidents"
            b.tvPicker1Addr.text = ""
            b.tvNoIncidents.visibility = View.VISIBLE
            clearDetailCard()
            return
        }

        pickers.forEachIndexed { i, (picker, tvName, tvAddr) ->
            val item = incidents.getOrNull(i)
            if (item != null) {
                picker.visibility = View.VISIBLE
                tvName.text = item.userName
                tvAddr.text = "${item.type} · ${item.address}"
                picker.setOnClickListener { selectIncidentAt(i) }
            } else {
                picker.visibility = View.GONE
            }
        }

        // Auto-select first
        selectIncidentAt(0)
    }

    private fun selectIncidentAt(idx: Int) {
        selectedIdx = idx
        val item = incidents.getOrNull(idx) ?: return

        // Update picker highlights + dot colors (red=SOS, orange=report)
        val pickers = listOf(b.pickerItem1, b.pickerItem2, b.pickerItem3)
        val dots    = listOf(b.dotPicker1,  b.dotPicker2,  b.dotPicker3)
        pickers.forEachIndexed { i, p ->
            p.setBackgroundResource(if (i == idx) R.drawable.bg_picker_item_active else R.drawable.bg_picker_item)
        }
        incidents.forEachIndexed { i, inc ->
            dots.getOrNull(i)?.setBackgroundResource(
                if (inc.isSos) R.drawable.bg_circle_red else R.drawable.bg_circle_orange)
        }

        // Update selected label
        b.tvSelectedLabel.text = "SELECTED: ${item.userName.uppercase(Locale.getDefault()).take(20)}"

        // Update detail card
        b.tvTrackName.text = if (item.isSos) "🚨 SOS — ${item.userName}" else item.userName
        val ago = System.currentTimeMillis() - item.timestamp
        val agoStr = when {
            ago < 60_000    -> "${ago / 1000}s ago"
            ago < 3_600_000 -> "${ago / 60_000}m ago"
            else            -> "${ago / 3_600_000}h ago"
        }
        val meta = buildString {
            if (item.victimName.isNotBlank())    append("Victim: ${item.victimName}")
            if (item.victimContact.isNotBlank()) append(" · ${item.victimContact}")
            if (item.description.isNotBlank())   append("\n${item.description.take(60)}")
            if (isEmpty()) append("${item.type} · $agoStr") else append(" · $agoStr")
        }
        b.tvTrackMeta.text = meta
        b.tvTrackUnit.text = item.unit.take(8).ifBlank { "—" }
        b.tvTrackEta.text  = "—"
        b.tvTrackDist.text = "—"
        b.tvIncidentAddress.text = item.address

        // Update destination on map only when we have valid coordinates
        if (item.lat != 0.0 && item.lon != 0.0) {
            destLat = item.lat
            destLon = item.lon
            // Place or move destMarker at the ACTUAL incident location
            if (destMarker == null) {
                destMarker = Marker(b.trackingMapView).apply {
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = resources.getDrawable(R.drawable.ic_location, theme)
                }
                b.trackingMapView.overlays.add(destMarker)
            }
            destMarker!!.position = GeoPoint(destLat, destLon)
            destMarker!!.title = if (item.isSos) "🚨 SOS: ${item.userName}" else "📍 ${item.userName}"
            b.trackingMapView.controller.animateTo(GeoPoint(destLat, destLon))
            b.trackingMapView.controller.setZoom(15.0)
        } else {
            // No valid location — remove stale marker, reset dest so we never route to a
            // previous incident's coordinates, don't move map
            destLat = 0.0
            destLon = 0.0
            destMarker?.let { b.trackingMapView.overlays.remove(it) }
            destMarker = null
            b.tvIncidentAddress.text = "📵 Location not yet available"
        }

        b.trackingMapView.invalidate()
        clearRoutes()

        // Listen to live location for this user
        liveListenerDocId = item.docId
        startLiveUserLocationListener(item.docId, item.isSos)
    }

    // ─── Live user location listener ─────────────────────────────────────────

    private fun startLiveUserLocationListener(docId: String, isSos: Boolean) {
        liveLocationListener?.remove()
        liveListenerUserId = null

        // For reports, userId is stored in the doc; for SOS we track the report doc itself
        FirebaseFirestore.getInstance()
            .collection(if (isSos) "sos_requests" else "reports")
            .document(docId).get()
            .addOnSuccessListener { doc ->
                // Selection may have changed while this lookup was in flight — bail out.
                if (liveListenerDocId != docId) return@addOnSuccessListener
                val userId = doc.getString("userId") ?: return@addOnSuccessListener
                liveListenerUserId = userId
                liveLocationListener = FirebaseFirestore.getInstance()
                    .collection("live_locations").document(userId)
                    .addSnapshotListener { snap, err ->
                        // Ignore a callback that arrives after the admin picked another incident.
                        if (liveListenerDocId != docId) return@addSnapshotListener
                        if (err != null || snap == null) return@addSnapshotListener
                        val lat  = snap.getDouble("latitude")  ?: return@addSnapshotListener
                        val lon  = snap.getDouble("longitude") ?: return@addSnapshotListener
                        val acc  = snap.getDouble("accuracy")  ?: 999.0
                        val name = snap.getString("userName")  ?: "User"

                        val moved = if (destLat != 0.0 || destLon != 0.0)
                            distanceBetween(destLat, destLon, lat, lon) else Double.MAX_VALUE
                        destLat = lat; destLon = lon

                        if (destMarker == null) {
                            destMarker = Marker(b.trackingMapView).apply {
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                                icon = resources.getDrawable(R.drawable.ic_location, theme)
                            }
                            b.trackingMapView.overlays.add(destMarker)
                        }
                        destMarker?.position = GeoPoint(lat, lon)
                        destMarker?.title = "📍 $name (±${acc.toInt()}m)"
                        b.trackingMapView.invalidate()

                        // Re-route automatically if a route is already shown and the user
                        // moved enough to make it stale.
                        if ((mainRouteResult != null || emergencyRouteResult != null) &&
                            !isFetchingRoute && moved > 30.0) {
                            fetchRoutes()
                        }
                    }
            }
    }

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = floatArrayOf(0f)
        android.location.Location.distanceBetween(lat1, lon1, lat2, lon2, r)
        return r[0].toDouble()
    }

    // ─── Map setup ───────────────────────────────────────────────────────────

    private fun setupMap() {
        b.trackingMapView.setTileSource(TileSourceFactory.MAPNIK)
        b.trackingMapView.setMultiTouchControls(true)
        b.trackingMapView.controller.setZoom(13.0)
        // Don't center on hardcoded coords — wait for real incident to load
        b.trackingMapView.controller.setCenter(GeoPoint(14.5995, 120.9842)) // Manila center

        b.trackingMapView.setOnTouchListener { v, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_MOVE ->
                    b.adminTrackingScrollView.requestDisallowInterceptTouchEvent(true)
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL ->
                    b.adminTrackingScrollView.requestDisallowInterceptTouchEvent(false)
            }
            v.onTouchEvent(event)
        }
        // destMarker is added later in selectIncidentAt() once real coordinates are known
        b.trackingMapView.invalidate()
    }

    // ─── Buttons ────────────────────────────────��────────────────────────────

    private fun setupButtons() {
        b.btnGetRoute.setOnClickListener { fetchRoutes() }

        b.btnLocationInfo.setOnClickListener {
            val item = incidents.getOrNull(selectedIdx)
            Toast.makeText(this,
                "Admin: ${"%.4f".format(adminLat)}, ${"%.4f".format(adminLon)}\n" +
                "Incident: ${"%.4f".format(destLat)}, ${"%.4f".format(destLon)}\n" +
                "Reporter: ${item?.userName ?: "—"}",
                Toast.LENGTH_LONG).show()
        }

        b.btnMainRoute.setOnClickListener { selectMainRoute() }
        b.btnAltRoute.setOnClickListener  { selectAltRoute()  }
        b.btnEmergencyRoute.setOnClickListener { selectEmergencyRoute() }

        b.btnRespondNow.setOnClickListener {
            val result = when (routeMode) {
                RouteMode.MAIN      -> mainRouteResult
                RouteMode.ALT       -> altRouteResult
                RouteMode.EMERGENCY -> emergencyRouteResult
            }
            if (result == null) {
                Toast.makeText(this, "Tap 'Get Route' first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val item = incidents.getOrNull(selectedIdx)
            if (item != null) {
                // Mark as responding in Firestore so the user sees "Incoming Responder"
                val collection = if (item.isSos) "sos_requests" else "reports"
                val adminName = com.google.firebase.auth.FirebaseAuth.getInstance()
                    .currentUser?.displayName
                    ?: getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "Responder")
                    ?: "Responder"
                FirebaseFirestore.getInstance()
                    .collection(collection).document(item.docId)
                    .update(mapOf(
                        "status"       to "responding",
                        "responderName" to adminName,
                        "responderLat"  to adminLat,
                        "responderLon"  to adminLon
                    ))
                    .addOnFailureListener { e -> Log.e("AdminTracking", "Respond update failed: ${e.message}") }
            }
            startActivity(Intent(this, AdminNavigationActivity::class.java).apply {
                putExtra("destLat",    destLat)
                putExtra("destLon",    destLon)
                putExtra("adminLat",   adminLat)
                putExtra("adminLon",   adminLon)
                val flat = result.points.flatMap { listOf(it.first, it.second) }.toDoubleArray()
                putExtra("routePoints", flat)
                putExtra("distanceM",   result.distanceM)
                putExtra("durationSec", result.durationSec)
                putExtra("docId",  item?.docId ?: "")
                putExtra("isSos",  item?.isSos ?: false)
                // Reporter's uid, so Navigation can keep following their live location.
                putExtra("userId", liveListenerUserId ?: "")
                // Emergency route = direct line, not a road route — Navigation must not try
                // to follow it as one (no road-based reroute/off-route logic applies).
                putExtra("isEmergencyDirect", routeMode == RouteMode.EMERGENCY)
            })
        }

        b.btnMarkDone.setOnClickListener {
            val item = incidents.getOrNull(selectedIdx)
            if (item == null) {
                Toast.makeText(this, "No incident selected", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            android.app.AlertDialog.Builder(this)
                .setTitle("Mark as Done?")
                .setMessage("Mark \"${item.userName}\" as completed? It will be removed from the dashboard and live tracking.")
                .setPositiveButton("✅ Done") { _, _ -> markIncidentCompleted(item) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    /** Mark the incident as completed in Firestore, then reload the list */
    private fun markIncidentCompleted(item: IncidentItem) {
        val collection = if (item.isSos) "sos_requests" else "reports"
        FirebaseFirestore.getInstance()
            .collection(collection).document(item.docId)
            .update(mapOf(
                "status"        to "completed",
                "responderName" to com.google.firebase.firestore.FieldValue.delete(),
                "responderLat"  to com.google.firebase.firestore.FieldValue.delete(),
                "responderLon"  to com.google.firebase.firestore.FieldValue.delete()
            ))
            .addOnSuccessListener {
                Toast.makeText(this, "✅ Incident marked as done", Toast.LENGTH_SHORT).show()
                liveLocationListener?.remove()
                liveLocationListener = null
                loadIncidents()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    // ─── Admin GPS ───────────────────────────────────────────────────────────

    @Suppress("MissingPermission")
    private fun startAdminLocationUpdates() {
        adminLocationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                adminLat = loc.latitude; adminLon = loc.longitude
                hasAdminFix = true
                if (adminMarker == null) {
                    adminMarker = Marker(b.trackingMapView).apply {
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = "Admin (You)"
                    }
                    b.trackingMapView.overlays.add(adminMarker)
                }
                adminMarker?.position = GeoPoint(adminLat, adminLon)
                adminMarker?.icon = resources.getDrawable(android.R.drawable.ic_menu_mylocation, theme)
                b.trackingMapView.invalidate()
            }
        }
        fusedClient.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                .setMinUpdateIntervalMillis(3_000L).build(),
            adminLocationCallback, Looper.getMainLooper()
        )
    }

    // ─── Route fetching ───────────────────────────────────────────────────────

    private fun fetchRoutes() {
        // Guard: destination must be valid (incident must have a GPS fix)
        if (destLat == 0.0 && destLon == 0.0) {
            Toast.makeText(this,
                "⚠️ Incident location not yet available.\nWait for the user's GPS to report.",
                Toast.LENGTH_LONG).show()
            return
        }
        // Location may have been toggled off mid-session — ask again rather than routing blind.
        if (!isLocationServicesEnabled()) {
            promptEnableLocationServices()
            return
        }
        if (isFetchingRoute) return
        isFetchingRoute = true

        b.btnGetRoute.isEnabled = false
        b.btnGetRoute.text = "Loading…"
        clearRoutes()

        lifecycleScope.launch {
            // Get a fresh fix before routing so Point A is never a stale/default location.
            refreshAdminFix()

            if (!hasAdminFix) {
                Toast.makeText(this@AdminTrackingActivity,
                    "⚠️ Waiting for your GPS fix — try again in a moment.", Toast.LENGTH_LONG).show()
                b.btnGetRoute.isEnabled = true
                b.btnGetRoute.text = "Get Route"
                isFetchingRoute = false
                return@launch
            }

            // Pass context so OSRM fallback works if ORS fails
            val main = OpenRouteServiceHelper.getRoute(adminLat, adminLon, destLat, destLon,
                applicationContext)
            mainRouteResult = main
            if (main != null) drawPolyline(main.points, RouteMode.MAIN)

            val alt = OpenRouteServiceHelper.getAlternativeRoute(adminLat, adminLon, destLat, destLon)
            altRouteResult = alt
            if (alt != null) drawPolyline(alt.points, RouteMode.ALT)

            // The emergency direct line needs no network call and never fails — always offer it.
            val emergency = OpenRouteServiceHelper.directRoute(adminLat, adminLon, destLat, destLon)
            emergencyRouteResult = emergency
            drawPolyline(emergency.points, RouteMode.EMERGENCY)

            if (main != null) {
                val distText = OpenRouteServiceHelper.formatDistance(main.distanceM)
                val timeText = OpenRouteServiceHelper.formatDuration(main.durationSec)
                val altText  = if (alt != null) " | Alt: ${OpenRouteServiceHelper.formatDistance(alt.distanceM)}" else ""
                val emText   = " | 🚨 Direct: ${OpenRouteServiceHelper.formatDistance(emergency.distanceM)}"
                b.tvRouteInfo.text    = "🚗 $distText • $timeText$altText$emText"
                b.tvRouteInfo.visibility = View.VISIBLE
                b.routeSelectorRow.visibility = View.VISIBLE
                b.tvTrackEta.text  = timeText
                b.tvTrackDist.text = distText
                selectMainRoute()
            } else {
                Toast.makeText(this@AdminTrackingActivity,
                    "❌ Road route unavailable — only the 🚨 Emergency direct route can be used.",
                    Toast.LENGTH_LONG).show()
                b.routeSelectorRow.visibility = View.VISIBLE
                selectEmergencyRoute()
            }
            b.btnGetRoute.isEnabled = true
            b.btnGetRoute.text = "Get Route"
            isFetchingRoute = false
        }
    }

    /** Suspend until a fresh admin GPS fix is applied (or fails/times out), used before routing. */
    @Suppress("MissingPermission")
    private suspend fun refreshAdminFix() {
        try {
            val loc = kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
            if (loc != null) {
                adminLat = loc.latitude
                adminLon = loc.longitude
                hasAdminFix = true
            }
        } catch (_: Exception) {
            // Keep whatever fix we already have (from lastLocation / location updates), if any.
        }
    }

    private fun drawPolyline(points: List<Pair<Double, Double>>, mode: RouteMode) {
        val geoPoints = points.map { GeoPoint(it.first, it.second) }
        val poly = Polyline(b.trackingMapView).apply {
            setPoints(geoPoints)
            when (mode) {
                RouteMode.MAIN -> {
                    outlinePaint.color = Color.parseColor("#FF1744")
                    outlinePaint.strokeWidth = 10f
                    outlinePaint.alpha = 255
                }
                RouteMode.ALT -> {
                    outlinePaint.color = Color.parseColor("#2196F3")
                    outlinePaint.strokeWidth = 8f
                    outlinePaint.alpha = 128
                    outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(20f, 10f), 0f)
                }
                RouteMode.EMERGENCY -> {
                    // Straight line, not a road route — dashed and distinctly colored so it's
                    // never mistaken for a real drivable path.
                    outlinePaint.color = Color.parseColor("#FF6D00")
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.alpha = 128
                    outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(24f, 14f), 0f)
                }
            }
        }
        when (mode) {
            RouteMode.MAIN      -> mainPolyline = poly
            RouteMode.ALT       -> altPolyline = poly
            RouteMode.EMERGENCY -> emergencyPolyline = poly
        }
        b.trackingMapView.overlays.add(poly)
        if (mode == RouteMode.MAIN) b.trackingMapView.zoomToBoundingBox(
            org.osmdroid.util.BoundingBox.fromGeoPoints(geoPoints), true, 80)
        b.trackingMapView.invalidate()
    }

    private fun selectMainRoute() {
        if (mainPolyline == null) { Toast.makeText(this, "No road route available", Toast.LENGTH_SHORT).show(); return }
        routeMode = RouteMode.MAIN
        mainPolyline?.outlinePaint?.alpha      = 255
        altPolyline?.outlinePaint?.alpha       = 128
        emergencyPolyline?.outlinePaint?.alpha = 60
        setRouteButtonSelected(b.btnMainRoute, "#FF1744")
        setRouteButtonUnselected(b.btnAltRoute, "#2196F3")
        setRouteButtonUnselected(b.btnEmergencyRoute, "#FF6D00")
        b.trackingMapView.invalidate()
    }

    private fun selectAltRoute() {
        if (altPolyline == null) { Toast.makeText(this, "No alternate route", Toast.LENGTH_SHORT).show(); return }
        routeMode = RouteMode.ALT
        mainPolyline?.outlinePaint?.alpha      = 128
        altPolyline?.outlinePaint?.alpha       = 255
        emergencyPolyline?.outlinePaint?.alpha = 60
        setRouteButtonSelected(b.btnAltRoute, "#2196F3")
        setRouteButtonUnselected(b.btnMainRoute, "#FF1744")
        setRouteButtonUnselected(b.btnEmergencyRoute, "#FF6D00")
        b.trackingMapView.invalidate()
    }

    /**
     * Selects the direct, ignore-the-road-graph "emergency" line. Warns every time it's
     * picked — this is not turn-by-turn guidance, the responder follows it using their own
     * judgment and only deviates from traffic rules where legally permitted (lights & sirens).
     */
    private fun selectEmergencyRoute() {
        if (emergencyPolyline == null) { Toast.makeText(this, "Tap 'Get Route' first", Toast.LENGTH_SHORT).show(); return }
        routeMode = RouteMode.EMERGENCY
        mainPolyline?.outlinePaint?.alpha      = 60
        altPolyline?.outlinePaint?.alpha       = 60
        emergencyPolyline?.outlinePaint?.alpha = 255
        setRouteButtonSelected(b.btnEmergencyRoute, "#FF6D00")
        setRouteButtonUnselected(b.btnMainRoute, "#FF1744")
        setRouteButtonUnselected(b.btnAltRoute, "#2196F3")
        b.trackingMapView.invalidate()
        Toast.makeText(this,
            "🚨 Direct line selected — not a road route. Only deviate from traffic rules " +
            "where legally permitted (lights & sirens).", Toast.LENGTH_LONG).show()
    }

    private fun setRouteButtonSelected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(colorHex))
        btn.setTextColor(Color.WHITE)
    }

    private fun setRouteButtonUnselected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
        btn.setTextColor(Color.parseColor(colorHex))
    }

    private fun clearRoutes() {
        mainPolyline?.let      { b.trackingMapView.overlays.remove(it) }
        altPolyline?.let       { b.trackingMapView.overlays.remove(it) }
        emergencyPolyline?.let { b.trackingMapView.overlays.remove(it) }
        mainPolyline = null; altPolyline = null; emergencyPolyline = null
        mainRouteResult = null; altRouteResult = null; emergencyRouteResult = null
        routeMode = RouteMode.MAIN
        b.tvRouteInfo.visibility      = View.GONE
        b.routeSelectorRow.visibility = View.GONE
        b.trackingMapView.invalidate()
    }

    override fun onResume() {
        super.onResume()
        b.trackingMapView.onResume()
        // Re-check every time this screen becomes visible: the admin may have just come back
        // from Settings after toggling Location — if it's on now, proceed automatically; if
        // it's still off, ask again.
        ensureLocationPermissionThenStart()
        // Always reload on resume so returning from Navigation (after Mark as Done)
        // immediately removes the completed incident from the list
        loadIncidents()
    }
    override fun onPause()  { super.onPause();  b.trackingMapView.onPause()  }

    override fun onDestroy() {
        super.onDestroy()
        if (::adminLocationCallback.isInitialized) fusedClient.removeLocationUpdates(adminLocationCallback)
        liveLocationListener?.remove()
    }

    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_tracking
        b.adminBottomNav.setOnItemSelectedListener {
            when (it.itemId) {
                R.id.admin_nav_home     -> { startActivity(Intent(this, AdminDashboardActivity::class.java)); true }
                R.id.admin_nav_reports  -> { startActivity(Intent(this, AdminReportsActivity::class.java)); true }
                R.id.admin_nav_tracking -> true
                R.id.admin_nav_settings -> { startActivity(Intent(this, AdminSettingsActivity::class.java)); true }
                else -> false
            }
        }
    }
}
