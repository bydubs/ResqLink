package com.rescuecircle.ui.admin

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.snackbar.Snackbar
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminTrackingBinding
import com.rescuecircle.databinding.ItemIncidentPickerBinding
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.NavigationRequest
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.utils.GeoUtils
import com.rescuecircle.utils.shouldSuggestWalkMode
import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.RoadChoice
import com.rescuecircle.routing.RouteChoice
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RoutingService
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.*

class AdminTrackingActivity : LocationAwareAdminActivity() {
    private companion object {
        /** Walk-mode suggestion re-arms once the responder is this far from the incident again. */
        const val WALK_MODE_REARM_M = 30.0
        /** Cards visible at once in the incident list; more scroll. */
        const val VISIBLE_PICKER_CARDS = 3
        /** Most incidents listed at all. */
        const val MAX_LISTED_INCIDENTS = 30
        /** How many of each kind one query fetches. */
        const val INCIDENT_QUERY_LIMIT = 20
    }
    private lateinit var b: ActivityAdminTrackingBinding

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
        val isSos:        Boolean = false,
        /** The report this row was built from, for repository calls. */
        val report:       Report
    )
    private val incidents = mutableListOf<IncidentItem>()
    // Index into [incidents] of the incident the admin picked, -1 when none. Nothing is selected
    // automatically, so a report coming in never steals the screen from what the admin is doing.
    private var selectedIdx = -1
    private var selectedDocId: String? = null
    private val pickerCards = mutableListOf<ItemIncidentPickerBinding>()
    private var loadJob: Job? = null
    private var reportsSubscription: Subscription? = null
    private var sosSubscription: Subscription? = null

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
    private val routing by lazy { RoutingService.create(applicationContext) }

    private var mainRouteResult:      RouteResult? = null
    private var altRouteResult:       RouteResult? = null
    private var emergencyRouteResult: RouteResult? = null

    private enum class RouteMode { MAIN, ALT, EMERGENCY }
    private var routeMode = RouteMode.MAIN
    // Road route (main or alt) to return to when the direct line is switched off again
    private var lastRoadMode = RouteMode.MAIN
    // True while walk mode is being suggested for the selected incident (responder < 15 m away):
    // the direct line is then a walking line, not the emergency drive-through-traffic route.
    private var walkSuggested = false
    /** The faster of main/alt when both exist; marked with ★ on the route button. */
    private var recommendedRoad: RoadChoice? = null
    private var isFetchingRoute = false
    // The incident+destination a route was last fetched automatically for, so a failed or
    // empty result isn't retried on every location update. Selecting the incident again retries.
    private var autoRouteKey: String? = null

    // The incident + reporter currently shown, so a stale live_locations callback from a
    // previously selected incident can never overwrite the current destination.
    private var liveListenerDocId: String? = null
    private var liveListenerUserId: String? = null

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var adminLocationCallback: LocationCallback
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var liveLocationSubscription: Subscription? = null
    private var adminUpdatesStarted = false

    override val locationOffMessage = "Turn on Location to see your position and get routes to incidents."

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
        b.pickerScroll.claimListDrags()
        setupButtons()
        setupBottomNav()
        ensureLocationReady()
        // Clear placeholders immediately so "Jessica Smith" never shows
        clearDetailCard()
    }

    /**
     * The admin flow (Login → AdminDashboard → Tracking) never passes through MainActivity,
     * which is the only place that used to request ACCESS_FINE_LOCATION. Without this, the
     * admin's GPS never becomes available and routing is permanently blocked — this is why
     * this screen (unlike AdminNavigationActivity) requests the runtime permission itself
     * (see LocationAwareAdminActivity.requestsRuntimePermission, true by default).
     */
    override fun onLocationReady() {
        if (!adminUpdatesStarted) {
            adminUpdatesStarted = true
            seedLastKnownAdminLocation()
            startAdminLocationUpdates()
        }
    }

    /** Seed adminLat/Lon from the last known fix so routing isn't blocked on a cold GPS start. */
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
        if (incidents.isEmpty()) {
            // First load: there is nothing to show yet, so show no picker card at all (never a
            // "Loading…" one) and no "No active incidents" line until we know it's true.
            clearDetailCard()
            b.tvSelectedLabel.text = "SELECTED: —"
            b.pickerContainer.removeAllViews()
            pickerCards.clear()
            b.tvNoIncidents.visibility = View.GONE
        }
        // Otherwise (a reload after switching screens) keep the current cards on screen until
        // the fresh list replaces them, so nothing flashes.

        loadJob?.cancel()   // a live update can arrive while a load is still running
        loadJob = lifecycleScope.launch {
            try {
                val list = mutableListOf<IncidentItem>()

                // ── 1. SOS FIRST — no orderBy to avoid composite-index requirement ─
                try {
                    for (sos in repository.getPendingSos(limit = INCIDENT_QUERY_LIMIT)) list.add(reportToIncident(sos))
                } catch (e: Exception) {
                    Log.w("AdminTracking", "SOS query failed: ${e.message}")
                }

                // ── 2. Active reports — separate queries per status to avoid index ��
                for (status in ReportStatus.activeStatuses) {
                    try {
                        for (report in repository.getReportsByStatus(status, limit = INCIDENT_QUERY_LIMIT)) {
                            // avoid duplicates from multiple queries
                            if (list.none { it.docId == report.id })
                                list.add(reportToIncident(report))
                        }
                    } catch (e: Exception) {
                        Log.w("AdminTracking", "Reports[$status] query failed: ${e.message}")
                    }
                }

                // Newest first. The picker shows 3 cards and scrolls for the rest.
                list.sortByDescending { it.timestamp }

                incidents.clear()
                incidents.addAll(list.take(MAX_LISTED_INCIDENTS))

                // ── If a specific doc was passed from dashboard, put it first ──────
                val forcedId = intent.getStringExtra("report_id")
                if (forcedId != null) {
                    val idx = incidents.indexOfFirst { it.docId == forcedId }
                    when {
                        idx > 0 -> { val item = incidents.removeAt(idx); incidents.add(0, item) }
                        idx == -1 -> {
                            // Not among the loaded incidents: look it up directly, but never bring
                            // back an incident that was already completed
                            repository.findReport(forcedId)
                                ?.takeIf { it.status != ReportStatus.COMPLETED }
                                ?.let { incidents.add(0, reportToIncident(it)) }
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
                // No picker cards at all; the "No active incidents" line below stands in for them
                b.pickerContainer.removeAllViews()
                pickerCards.clear()
                b.tvNoIncidents.visibility = View.VISIBLE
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

    private fun reportToIncident(r: Report): IncidentItem {
        val isSos = r.isSos
        val lat = r.latitude ?: 0.0
        val lon = r.longitude ?: 0.0
        val userName = r.userName?.takeIf { it.isNotBlank() }
            ?: if (isSos) "SOS Alert" else "Unknown User"
        val address = r.address?.takeIf { it.isNotBlank() }
            ?: if (lat != 0.0) "${"%.4f".format(lat)}, ${"%.4f".format(lon)}" else "Location unknown"
        val type = if (isSos) "🚨 SOS" else r.typeLabel
        return IncidentItem(
            docId         = r.id,
            userName      = userName,
            address       = address,
            type          = type,
            unit          = r.respondersLabel("/"),
            victimName    = r.victimName ?: "",
            victimContact = r.victimContact ?: "",
            description   = r.description ?: "",
            lat           = lat,
            lon           = lon,
            timestamp     = r.timestamp,
            isSos         = isSos,
            report        = r
        )
    }

    /** Nothing selected: no card highlighted, empty detail card, no route or pin on the map. */
    private fun showNoSelection() {
        selectedIdx = -1
        selectedDocId = null
        liveListenerDocId = null
        liveLocationSubscription?.cancel()
        highlightPicker(-1)
        clearDetailCard()
        clearRoutes()
        // The pin (and destination) belonged to the incident that is no longer selected
        destMarker?.let { b.trackingMapView.overlays.remove(it) }
        destMarker = null
        destLat = 0.0
        destLon = 0.0
        b.tvIncidentAddress.text = ""
        b.trackingMapView.invalidate()
    }

    /** One card per incident in a list that shows about 3 and scrolls for the rest. */
    private fun renderPickers() {
        b.pickerContainer.removeAllViews()
        pickerCards.clear()
        incidents.forEachIndexed { i, item ->
            val card = ItemIncidentPickerBinding.inflate(layoutInflater, b.pickerContainer, false)
            card.tvPickerName.text = item.userName
            card.tvPickerAddr.text = "${item.type} · ${item.address}"
            card.dotPicker.setBackgroundResource(if (item.isSos) R.drawable.bg_circle_red else R.drawable.bg_circle_orange)
            card.root.setOnClickListener { selectIncidentAt(i) }
            b.pickerContainer.addView(card.root)
            pickerCards += card
        }
        b.pickerScroll.post {
            val lp = b.pickerScroll.layoutParams
            val first = pickerCards.firstOrNull()?.root
            lp.height = if (pickerCards.size > VISIBLE_PICKER_CARDS && first != null && first.height > 0) {
                val perCard = first.height + (first.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin.let { it ?: 0 }
                perCard * VISIBLE_PICKER_CARDS
            } else android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            b.pickerScroll.layoutParams = lp
        }
    }

    /** Highlights card [selected] (-1 for none). */
    private fun highlightPicker(selected: Int) {
        pickerCards.forEachIndexed { i, card ->
            card.root.setBackgroundResource(if (i == selected) R.drawable.bg_picker_item_active else R.drawable.bg_picker_item)
        }
    }

    private fun populatePickers() {
        renderPickers()

        if (incidents.isEmpty()) {
            // No picker cards; the "No active incidents" line stands in for them
            b.tvNoIncidents.visibility = View.VISIBLE
            showNoSelection()
            return
        }
        b.tvNoIncidents.visibility = View.GONE

        // Nothing is selected automatically. Only two cases pick an incident for the admin:
        //  - they opened Tracking from a specific incident (dashboard row / report), once
        //  - they had already picked one and it is still in the list, so a reload keeps it
        val forced = intent.getStringExtra("report_id")
        val keep   = selectedDocId
        val idx = when {
            forced != null && incidents.firstOrNull()?.docId == forced -> 0
            keep != null -> incidents.indexOfFirst { it.docId == keep }
            else -> -1
        }
        if (forced != null) intent.removeExtra("report_id")
        if (idx >= 0) selectIncidentAt(idx) else showNoSelection()
    }

    private fun selectIncidentAt(idx: Int) {
        val item = incidents.getOrNull(idx) ?: return
        selectedIdx = idx
        selectedDocId = item.docId

        highlightPicker(idx)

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

        autoRouteKey = null   // every (re)selection gets its own automatic route, e.g. after a reload
        tryAutoRoute()
    }

    // ─── Live user location listener ─────────────────────────────────────────

    private fun startLiveUserLocationListener(docId: String, isSos: Boolean) {
        liveLocationSubscription?.cancel()
        liveListenerUserId = null

        // For reports, userId is stored in the doc; for SOS we track the report doc itself
        lifecycleScope.launch {
            val userId = try { repository.getReport(docId, isSos)?.userId } catch (e: Exception) { null }
                ?: return@launch
            // Selection may have changed while this lookup was in flight — bail out.
            if (liveListenerDocId != docId) return@launch
            liveListenerUserId = userId
            liveLocationSubscription = repository.observeLiveLocation(
                userId,
                onError = { e -> Log.w("AdminTracking", "Live location error: ${e.message}") }
            ) { loc ->
                // Ignore a callback that arrives after the admin picked another incident.
                if (liveListenerDocId != docId) return@observeLiveLocation
                val lat  = loc.latitude
                val lon  = loc.longitude
                val acc  = loc.accuracy
                val name = loc.userName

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
                        } else {
                            tryAutoRoute()   // the incident's location may only just have arrived
                        }
                    }
            }
    }

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        GeoUtils.distanceMeters(lat1, lon1, lat2, lon2)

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

    /**
     * Brief message shown at the TOP of the screen. A Toast sits at the bottom, right on top of the
     * route buttons and Respond Now, so it hid exactly what the responder is about to tap.
     */
    private fun showMessage(msg: String, long: Boolean = false) {
        val root = b.root
        val snack = Snackbar.make(root, msg, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
        val tv = snack.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        tv.maxLines = 6
        snack.setAction("OK") { snack.dismiss() }
        val lp = snack.view.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams
        lp.gravity = android.view.Gravity.TOP
        lp.topMargin = (ViewCompat.getRootWindowInsets(root)
            ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0) +
            (8 * resources.displayMetrics.density).toInt()
        snack.view.layoutParams = lp
        snack.show()
    }

    // ─── Buttons ────────────────────────────────��────────────────────────────

    private fun setupButtons() {

        b.btnLocationInfo.setOnClickListener {
            val item = incidents.getOrNull(selectedIdx)
            showMessage("Admin: ${"%.4f".format(adminLat)}, ${"%.4f".format(adminLon)}\n" +
                "Incident: ${"%.4f".format(destLat)}, ${"%.4f".format(destLon)}\n" +
                "Reporter: ${item?.userName ?: "—"}", long = true)
        }

        b.btnMainRoute.setOnClickListener { toggleRoadRoute() }
        b.btnEmergencyRoute.setOnClickListener { toggleDirectLine() }

        b.btnRespondNow.setOnClickListener {
            val result = when (routeMode) {
                RouteMode.MAIN      -> mainRouteResult
                RouteMode.ALT       -> altRouteResult
                RouteMode.EMERGENCY -> emergencyRouteResult
            }
            val item = incidents.getOrNull(selectedIdx)
            if (item == null) {
                showMessage("Select an incident first")
                return@setOnClickListener
            }
            if (result == null) {
                showMessage("The route is still loading")
                return@setOnClickListener
            }
            if (item != null) {
                // Mark as responding in Firestore so the user sees "Incoming Responder"
                val adminName = com.google.firebase.auth.FirebaseAuth.getInstance()
                    .currentUser?.displayName
                    ?: getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "Responder")
                    ?: "Responder"
                lifecycleScope.launch {
                    try { repository.markResponding(item.report, adminName, adminLat, adminLon) }
                    catch (e: Exception) { Log.e("AdminTracking", "Respond update failed: ${e.message}") }
                }
            }
            startActivity(Intent(this, AdminNavigationActivity::class.java).apply {
                putExtra(NavigationRequest.EXTRA_KEY, NavigationRequest(
                    destLat = destLat,
                    destLon = destLon,
                    adminLat = adminLat,
                    adminLon = adminLon,
                    routePoints = result.points,
                    distanceM = result.distanceM,
                    durationSec = result.durationSec,
                    docId = item?.docId ?: "",
                    isSos = item?.isSos ?: false,
                    userId = liveListenerUserId ?: "",
                    // Walk mode (< 15 m) uses the direct line but not the emergency-drive behaviour;
                    // Navigation then switches to walking on its own
                    isEmergencyDirect = routeMode == RouteMode.EMERGENCY && !walkSuggested
                ))
            })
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
                tryAutoRoute()   // the first GPS fix may be what the selected incident was waiting for
                checkWalkModeProximity()
            }
        }
        fusedClient.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                .setMinUpdateIntervalMillis(3_000L).build(),
            adminLocationCallback, Looper.getMainLooper()
        )
    }

    // ─── Route fetching ───────────────────────────────────────────────────────

    /**
     * Fetches the route to the selected incident by itself as soon as everything needed is
     * known (a real incident location, this admin's GPS fix, Location switched on), so the admin
     * doesn't have to ask for it. Quiet on failure: it just waits for the missing piece
     * (called again on the next fix / live location) and never shows a dialog or toast.
     */
    private fun tryAutoRoute() {
        val item = incidents.getOrNull(selectedIdx) ?: return
        if (destLat == 0.0 && destLon == 0.0) return
        if (!hasAdminFix || !isLocationServicesEnabled()) return
        if (isFetchingRoute || mainRouteResult != null || emergencyRouteResult != null) return
        val key = "${item.docId}@$destLat,$destLon"
        if (autoRouteKey == key) return
        autoRouteKey = key
        fetchRoutes(auto = true)
    }

    /**
     * Live version of the walk-mode rule: once routes are loaded, suggest walk mode the moment the
     * responder comes within [com.rescuecircle.utils.WALK_MODE_ENTER_M]. It is suggested once per
     * approach, and re-armed after moving [WALK_MODE_REARM_M] away so the responder can switch back
     * to the road route without being pulled into walk mode again.
     */
    private fun checkWalkModeProximity() {
        if (emergencyRouteResult == null || (destLat == 0.0 && destLon == 0.0)) return
        val dist = GeoUtils.distanceMeters(adminLat, adminLon, destLat, destLon)
        if (walkSuggested) {
            if (dist > WALK_MODE_REARM_M) walkSuggested = false
        } else if (shouldSuggestWalkMode(dist)) {
            suggestWalkMode(dist)
        }
    }

    private fun fetchRoutes(auto: Boolean = false) {
        // Guard: destination must be valid (incident must have a GPS fix)
        if (destLat == 0.0 && destLon == 0.0) {
            if (!auto) showMessage("⚠️ Incident location not yet available.\nWait for the user's GPS to report.", long = true)
            return
        }
        // Location may have been toggled off mid-session — ask again rather than routing blind.
        if (!isLocationServicesEnabled()) {
            if (!auto) promptEnableLocationServices()
            return
        }
        if (isFetchingRoute) return
        isFetchingRoute = true

        clearRoutes()
        b.tvRouteInfo.text = "🔎 Finding the route…"
        b.tvRouteInfo.visibility = View.VISIBLE

        lifecycleScope.launch {
            // Get a fresh fix before routing so Point A is never a stale/default location.
            refreshAdminFix()

            if (!hasAdminFix) {
                if (!auto) showMessage("⚠️ Waiting for your GPS fix — try again in a moment.", long = true)
                b.tvRouteInfo.visibility = View.GONE
                isFetchingRoute = false
                return@launch
            }

            val main = routing.getRoute(adminLat, adminLon, destLat, destLon)
            mainRouteResult = main
            if (main != null) drawPolyline(main.points, RouteMode.MAIN)

            val alt = routing.getAlternativeRoute(adminLat, adminLon, destLat, destLon)
            altRouteResult = alt
            if (alt != null) drawPolyline(alt.points, RouteMode.ALT)

            // The emergency direct line needs no network call and never fails — always offer it.
            val emergency = routing.directRoute(adminLat, adminLon, destLat, destLon)
            emergencyRouteResult = emergency
            drawPolyline(emergency.points, RouteMode.EMERGENCY)

            val rec = RouteChoice.recommend(main, alt)
            recommendedRoad = if (alt != null) rec?.best else null   // only worth flagging with two routes to choose from
            if (main != null) {
                val useAlt   = rec?.best == RoadChoice.ALT && alt != null
                val chosen   = if (useAlt) alt!! else main
                val distText = RouteFormat.formatDistance(chosen.distanceM)
                val timeText = RouteFormat.formatDuration(chosen.durationSec)
                val otherText = when {
                    alt == null -> ""
                    useAlt -> " | Main: ${RouteFormat.formatDistance(main.distanceM)}"
                    else   -> " | Alt: ${RouteFormat.formatDistance(alt.distanceM)}"
                }
                val emText   = " | 🚨 Direct: ${RouteFormat.formatDistance(emergency.distanceM)}"
                val why = when {
                    main.isCached -> "\n📴 Offline — showing the saved route from ${savedAgo(main.cachedAtMs)}"
                    rec == null || alt == null -> ""
                    useAlt -> "\n★ Alt route is faster — saves ${RouteFormat.formatDuration(rec.savedSec)}"
                    else   -> "\n★ Main route is the fastest"
                }
                b.tvRouteInfo.text    = "🚗 $distText • $timeText$otherText$emText$why"
                b.tvRouteInfo.visibility = View.VISIBLE
                b.routeSelectorRow.visibility = View.VISIBLE
                if (useAlt) selectAltRoute() else selectMainRoute()
            } else {
                showMessage("❌ Road route unavailable — only the direct line can be used.", long = true)
                b.tvRouteInfo.visibility = View.GONE
                b.routeSelectorRow.visibility = View.VISIBLE
                selectEmergencyRoute()
            }
            // Already right there: suggest walking instead of following a road route
            if (shouldSuggestWalkMode(emergency.distanceM)) suggestWalkMode(emergency.distanceM)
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

    // ─── Route buttons ────────────────────────────────────────────────────────
    // Two buttons: one that flips between the main and the alternate road route, and one for the
    // direct line. Pressing the direct line again goes back to the road route you had.

    private fun selectMainRoute() {
        if (mainPolyline == null) { showMessage("No road route available"); return }
        routeMode = RouteMode.MAIN
        lastRoadMode = RouteMode.MAIN
        mainPolyline?.outlinePaint?.alpha      = 255
        altPolyline?.outlinePaint?.alpha       = 128
        emergencyPolyline?.outlinePaint?.alpha = 60
        updateRouteButtons()
        showRouteFigures(mainRouteResult)
        b.trackingMapView.invalidate()
    }

    private fun selectAltRoute() {
        if (altPolyline == null) { showMessage("No alternate route"); return }
        routeMode = RouteMode.ALT
        lastRoadMode = RouteMode.ALT
        mainPolyline?.outlinePaint?.alpha      = 128
        altPolyline?.outlinePaint?.alpha       = 255
        emergencyPolyline?.outlinePaint?.alpha = 60
        updateRouteButtons()
        showRouteFigures(altRouteResult)
        b.trackingMapView.invalidate()
    }

    /**
     * Selects the direct, ignore-the-road-graph line. Warns each time it's picked — this is not
     * turn-by-turn guidance, the responder follows it using their own judgment and only
     * deviates from traffic rules where legally permitted (lights & sirens).
     */
    private fun selectEmergencyRoute(warn: Boolean = true) {
        if (emergencyPolyline == null) { showMessage("The route is still loading"); return }
        routeMode = RouteMode.EMERGENCY
        mainPolyline?.outlinePaint?.alpha      = 60
        altPolyline?.outlinePaint?.alpha       = 60
        emergencyPolyline?.outlinePaint?.alpha = 255
        updateRouteButtons()
        showRouteFigures(emergencyRouteResult)
        b.trackingMapView.invalidate()
        if (warn) showMessage("➤ Direct line selected — not a road route. Only deviate from traffic rules " +
            "where legally permitted (lights & sirens).", long = true)
    }

    /** Responder is already very close: suggest walking straight to the point instead of routing. */
    private fun suggestWalkMode(distanceM: Double) {
        walkSuggested = true
        selectEmergencyRoute(warn = false)
        val msg = "🚶 Only ${distanceM.toInt()} m away — walk mode suggested. Follow the direct line."
        b.tvRouteInfo.text = msg
        b.tvRouteInfo.visibility = View.VISIBLE
        showMessage(msg, long = true)
    }

    /** Main ⇄ alternate. From the direct line it returns to the road route you last had. */
    private fun toggleRoadRoute() {
        when (routeMode) {
            RouteMode.MAIN      -> if (altPolyline != null) selectAltRoute()
                                   else showMessage("No alternate route")
            RouteMode.ALT       -> selectMainRoute()
            RouteMode.EMERGENCY -> if (lastRoadMode == RouteMode.ALT && altPolyline != null) selectAltRoute()
                                   else if (mainPolyline != null) selectMainRoute()
                                   else showMessage("No road route available")
        }
    }

    /** Direct line on/off: pressing it again returns to the road route. */
    private fun toggleDirectLine() {
        if (routeMode != RouteMode.EMERGENCY) { selectEmergencyRoute(); return }
        if (lastRoadMode == RouteMode.ALT && altPolyline != null) selectAltRoute()
        else if (mainPolyline != null) selectMainRoute()
        else showMessage("No road route available")
    }

    /** Labels and colours for the two route buttons, from the current [routeMode]. */
    private fun updateRouteButtons() {
        val roadShown = if (routeMode == RouteMode.EMERGENCY) lastRoadMode else routeMode
        val (label, color) = if (roadShown == RouteMode.ALT) "╌ Alt route" to "#2196F3" else "● Main route" to "#FF1744"
        val star = if (recommendedRoad != null &&
            (recommendedRoad == RoadChoice.ALT) == (roadShown == RouteMode.ALT)) " ★" else ""
        b.btnMainRoute.text = label + star
        if (routeMode == RouteMode.EMERGENCY) setRouteButtonUnselected(b.btnMainRoute, color)
        else setRouteButtonSelected(b.btnMainRoute, color)

        if (routeMode == RouteMode.EMERGENCY) setRouteButtonSelected(b.btnEmergencyRoute, "#FF6D00")
        else setRouteButtonUnselected(b.btnEmergencyRoute, "#FF6D00")
    }

    /** "12 min ago" for a saved route's timestamp. */
    private fun savedAgo(savedAtMs: Long?): String {
        val sec = ((System.currentTimeMillis() - (savedAtMs ?: return "earlier")) / 1000.0).coerceAtLeast(0.0)
        return if (sec < 60) "just now" else RouteFormat.formatDuration(sec) + " ago"
    }

    /** ETA and distance for the route that is currently shown. */
    private fun showRouteFigures(route: RouteResult?) {
        route ?: return
        b.tvTrackEta.text  = RouteFormat.formatDuration(route.durationSec)
        b.tvTrackDist.text = RouteFormat.formatDistance(route.distanceM)
    }

    private fun setRouteButtonSelected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(colorHex))
        btn.setTextColor(Color.WHITE)
    }

    private fun setRouteButtonUnselected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
        btn.setTextColor(Color.parseColor(colorHex))
        btn.strokeColor = android.content.res.ColorStateList.valueOf(Color.parseColor(colorHex))
        btn.strokeWidth = (1 * resources.displayMetrics.density).toInt()
    }

    private fun clearRoutes() {
        mainPolyline?.let      { b.trackingMapView.overlays.remove(it) }
        altPolyline?.let       { b.trackingMapView.overlays.remove(it) }
        emergencyPolyline?.let { b.trackingMapView.overlays.remove(it) }
        mainPolyline = null; altPolyline = null; emergencyPolyline = null
        mainRouteResult = null; altRouteResult = null; emergencyRouteResult = null
        routeMode = RouteMode.MAIN
        lastRoadMode = RouteMode.MAIN
        walkSuggested = false
        recommendedRoad = null
        b.tvRouteInfo.visibility      = View.GONE
        b.routeSelectorRow.visibility = View.GONE
        b.trackingMapView.invalidate()
    }

    override fun onStart() {
        super.onStart()
        // Update the list when a report or SOS comes in, is taken, or is completed. The first
        // snapshot of each listener just repeats what onResume already loads, so skip it.
        var reportsReady = false
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.w("AdminTracking", "Reports listener error: ${e.message}") }
        ) { if (reportsReady) loadIncidents(); reportsReady = true }
        var sosReady = false
        sosSubscription = repository.observePendingSos(
            onError = { e -> Log.w("AdminTracking", "SOS listener error: ${e.message}") }
        ) { if (sosReady) loadIncidents(); sosReady = true }
    }

    override fun onStop() {
        super.onStop()
        reportsSubscription?.cancel(); reportsSubscription = null
        sosSubscription?.cancel(); sosSubscription = null
    }

    override fun onResume() {
        super.onResume()
        b.trackingMapView.onResume()
        // Re-check every time this screen becomes visible: the admin may have just come back
        // from Settings after toggling Location — if it's on now, proceed automatically; if
        // it's still off, ask again.
        ensureLocationReady()
        // Always reload on resume so returning from Navigation (after Mark as Done)
        // immediately removes the completed incident from the list
        loadIncidents()
    }
    override fun onPause()  { super.onPause();  b.trackingMapView.onPause()  }

    override fun onDestroy() {
        super.onDestroy()
        if (::adminLocationCallback.isInitialized) fusedClient.removeLocationUpdates(adminLocationCallback)
        liveLocationSubscription?.cancel()
    }

    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_tracking
        b.adminBottomNav.setOnItemSelectedListener { AdminTabNavigator.switchTo(this, AdminTab.TRACKING, it.itemId) }
    }
}
