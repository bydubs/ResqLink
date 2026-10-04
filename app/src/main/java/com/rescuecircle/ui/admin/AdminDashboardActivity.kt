package com.rescuecircle.ui.admin

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminDashboardBinding
import com.rescuecircle.databinding.ItemDashboardIncidentBinding
import com.rescuecircle.model.DashboardSummary
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.utils.GeoUtils
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Calendar

class AdminDashboardActivity : AppCompatActivity() {
    private companion object {
        /** Rows visible at once in the "requesting help" list; more scroll. */
        const val VISIBLE_INCIDENT_ROWS = 3
        /** Most incidents listed at all (the map still shows the same ones). */
        const val MAX_LISTED_INCIDENTS = 30
        /** How often the lists are re-checked for requests that have just passed their 95 minutes. */
        const val EXPIRY_TICK_MS = 60_000L
        /** Redraw/re-rank only after the responder has moved this far since the last time. */
        const val RERANK_DISTANCE_M = 25.0
        /** Road ETAs are requested for at most this many of the nearest incidents. */
        const val ETA_CANDIDATES = 25
        /** Road ETAs are refetched after the responder moves this far, or after this long. */
        const val ETA_REFETCH_DISTANCE_M = 250.0
        const val ETA_MAX_AGE_MS = 120_000L
    }
    private lateinit var b: ActivityAdminDashboardBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var dashboardJob: Job? = null

    // Last fetched data, so lists can be redrawn (expiry, responder moved) without refetching.
    private var allSos: List<Report> = emptyList()
    private var allReports: List<Report> = emptyList()
    private var pendingSos: List<Report> = emptyList()

    // This responder's position, for nearest-first ordering. Null until the first fix (or when
    // location permission hasn't been granted), in which case the lists stay newest-first.
    private var responderLat: Double? = null
    private var responderLon: Double? = null
    // Road ETA (seconds) from the responder to each incident, keyed by Report.key. Empty until a
    // table request succeeds (or when offline), in which case ranking uses straight-line estimates.
    private val routing by lazy { RoutingService.create(applicationContext) }
    private var etaByKey: Map<String, Double> = emptyMap()
    private var etaKeys: Set<String> = emptySet()
    private var etaOrigin: Pair<Double, Double>? = null
    private var etaFetchedAt = 0L
    private var etaJob: Job? = null
    private var fusedClient: FusedLocationProviderClient? = null
    private var locationCallback: LocationCallback? = null
    private val expiryHandler = Handler(Looper.getMainLooper())
    private val expiryTick = object : Runnable {
        override fun run() {
            renderSosList()
            renderDashboard()
            expiryHandler.postDelayed(this, EXPIRY_TICK_MS)
        }
    }

    // The SOS pin (fixed at press point) and the breadcrumb trail the sender has left since,
    // keyed by sos_requests doc id so multiple active SOS signals can show at once.
    private val sosSignalMarkers = mutableMapOf<String, Marker>()
    private val sosSignalTracks  = mutableMapOf<String, Polyline>()
    // Guards against a slow, in-flight track fetch from a previous reload landing after a
    // newer reload already cleared/redrew the map — without this, a stale line for a resolved
    // or superseded SOS could get added and never cleaned up.
    private val sosTrackRequestSeq = mutableMapOf<String, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        b = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(b.root)

        setupGreeting()
        setupMap()
        b.sosScroll.claimListDrags()
        b.incidentScroll.claimListDrags()
        loadDashboardData()
        startSosListener()
        startReportsListener()

        b.tvSeeAll.setOnClickListener {
            startActivity(Intent(this, AdminReportsActivity::class.java))
        }
        b.tvExpandMap.setOnClickListener {
            startActivity(Intent(this, AdminTrackingActivity::class.java))
        }

        setupBottomNav()
    }

    override fun onResume() {
        super.onResume()
        b.adminMapView.onResume()
        loadDashboardData()
        startResponderLocation()
        expiryHandler.postDelayed(expiryTick, EXPIRY_TICK_MS)
    }

    override fun onPause() {
        super.onPause()
        b.adminMapView.onPause()
        stopResponderLocation()
        expiryHandler.removeCallbacks(expiryTick)
    }

    /** The responder's position drives nearest-first ordering; skipped quietly without permission. */
    @SuppressLint("MissingPermission")
    private fun startResponderLocation() {
        if (locationCallback != null) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val client = fusedClient ?: LocationServices.getFusedLocationProviderClient(this).also { fusedClient = it }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val moved = responderLat?.let { la -> responderLon?.let { lo ->
                    GeoUtils.distanceMeters(la, lo, loc.latitude, loc.longitude) } }
                responderLat = loc.latitude; responderLon = loc.longitude
                if (moved == null || moved >= RERANK_DISTANCE_M) {
                    renderSosList()
                    renderDashboard()
                    refreshEtas()
                }
            }
        }
        locationCallback = callback
        client.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 15_000L)
                .setMinUpdateDistanceMeters(RERANK_DISTANCE_M.toFloat()).build(),
            callback, Looper.getMainLooper()
        )
    }

    private fun stopResponderLocation() {
        locationCallback?.let { fusedClient?.removeLocationUpdates(it) }
        locationCallback = null
    }

    /** [incidents] quickest to reach first, or unchanged while the responder's position is unknown. */
    private fun rankForResponder(incidents: List<Report>): List<Report> {
        val lat = responderLat ?: return incidents
        val lon = responderLon ?: return incidents
        return DashboardSummary.nearestFirst(incidents, lat, lon, etaByKey)
    }

    /** " · 1.2 km · 4 min" after a row's text: distance when the position is known, plus road ETA when fetched. */
    private fun distanceSuffix(r: Report): String {
        val lat = responderLat ?: return ""
        val lon = responderLon ?: return ""
        val m = r.distanceFromM(lat, lon) ?: return ""
        val eta = etaByKey[r.key]?.let { " · " + RouteFormat.formatDuration(it) } ?: ""
        return " · " + RouteFormat.formatDistance(m) + eta
    }

    /**
     * Asks the router for the road travel time from the responder to the nearest few incidents, so
     * the lists rank by time to reach rather than straight-line distance. Skipped when nothing has
     * changed (same incidents, responder hasn't moved far, recent result); on any failure the old
     * ETAs are kept and ranking falls back to straight-line estimates.
     */
    private fun refreshEtas() {
        val lat = responderLat ?: return
        val lon = responderLon ?: return
        val now = System.currentTimeMillis()
        val candidates = (allSos + allReports + pendingSos)
            .filter { it.statusOrPending.isActive && !it.isExpired(now) && it.hasLocation }
            .distinctBy { it.key }
            .sortedBy { it.distanceFromM(lat, lon) ?: Double.MAX_VALUE }
            .take(ETA_CANDIDATES)
        if (candidates.isEmpty()) return

        val keys = candidates.map { it.key }.toSet()
        val origin = etaOrigin
        val unchanged = keys == etaKeys && origin != null &&
            GeoUtils.distanceMeters(origin.first, origin.second, lat, lon) < ETA_REFETCH_DISTANCE_M &&
            now - etaFetchedAt < ETA_MAX_AGE_MS
        if (unchanged) return

        etaJob?.cancel()
        etaJob = lifecycleScope.launch {
            val durations = routing.travelTimesFrom(
                lat, lon, candidates.map { it.latitude!! to it.longitude!! }
            ) ?: return@launch
            etaByKey = candidates.zip(durations).mapNotNull { (r, d) -> d?.let { r.key to it } }.toMap()
            etaKeys = keys
            etaOrigin = lat to lon
            etaFetchedAt = System.currentTimeMillis()
            renderSosList()
            renderDashboard()
        }
    }

    /** A new (or completed) incident report reloads the dashboard, as an SOS already does. */
    private fun startReportsListener() {
        reportsSubscription?.cancel()
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("AdminDashboard", "Reports listener error: ${e.message}") }
        ) { loadDashboardData() }
    }

    private fun startSosListener() {
        sosSubscription?.cancel()
        sosSubscription = repository.observePendingSos(
            onError = { e -> Log.e("AdminDashboard", "SOS listener error: ${e.message}") }
        ) { all ->
            pendingSos = all
            // Reload full dashboard so row list + all counters refresh
            loadDashboardData()
            renderSosList()
            refreshEtas()
        }
    }

    /**
     * The red SOS list at the top: pending requests that haven't expired, nearest to the responder
     * first. Redrawn from [pendingSos] without a network call, so it also runs on the expiry tick
     * and whenever the responder's position changes.
     */
    private fun renderSosList() {
        val docs = rankForResponder(pendingSos.filterNot { it.isExpired(System.currentTimeMillis()) })
        run {
                // ── Keep the Immediate counter card in sync in real-time ──────────
                b.tvSosCount.text      = docs.size.toString()
                b.tvImmediateCount.text = docs.size.toString()

                if (docs.isEmpty()) {
                    b.sosListContainer.visibility = View.GONE
                    b.tvNoSos.visibility = View.VISIBLE
                } else {
                    b.tvNoSos.visibility = View.GONE
                    b.sosListContainer.visibility = View.VISIBLE
                    b.sosRows.removeAllViews()

                    docs.take(MAX_LISTED_INCIDENTS).forEach { doc ->
                        val userName  = doc.userName ?: "Unknown"
                        val reason    = doc.description ?: "SOS"
                        val lat       = doc.latitude
                        val lon       = doc.longitude
                        val ts        = doc.timestamp
                        val ago       = System.currentTimeMillis() - ts
                        val timeText  = when {
                            ago < 60_000   -> "${ago / 1000}s ago"
                            ago < 3600_000 -> "${ago / 60_000}m ago"
                            else           -> "${ago / 3600_000}h ago"
                        }

                        // Build a row for each SOS
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, 12, 0, 12)
                        }

                        val infoLayout = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }

                        val tvName = TextView(this).apply {
                            text = " $userName"
                            textSize = 14f
                            setTextColor(Color.parseColor("#FF3B30"))
                            setTypeface(null, android.graphics.Typeface.BOLD)
                        }
                        val tvReason = TextView(this).apply {
                            text = reason
                            textSize = 12f
                            setTextColor(Color.WHITE)
                        }
                        val tvCoords = TextView(this).apply {
                            text = if (lat != null && lon != null) " ${"%.4f".format(lat)}, ${"%.4f".format(lon)}${distanceSuffix(doc)}" else " Location unavailable"
                            textSize = 11f
                            setTextColor(Color.LTGRAY)
                        }

                        infoLayout.addView(tvName)
                        infoLayout.addView(tvReason)
                        infoLayout.addView(tvCoords)

                        val tvTime = TextView(this).apply {
                            text = timeText
                            textSize = 11f
                            setTextColor(Color.LTGRAY)
                            gravity = android.view.Gravity.END
                        }

                        row.addView(infoLayout)
                        row.addView(tvTime)

                        // Tap row → zoom map to SOS location + mark it + open tracking
                        if (lat != null && lon != null) {
                            row.setOnClickListener {
                                b.adminMapView.controller.animateTo(GeoPoint(lat, lon))
                                b.adminMapView.controller.setZoom(16.0)
                                addDotToMap(lat, lon, " SOS: $userName", docId = doc.id, isSos = true,
                                    userId = doc.userId ?: "", sinceTimestamp = ts)
                                b.adminMapView.invalidate()
                                // Open tracking for this SOS
                                startActivity(
                                    Intent(this, AdminTrackingActivity::class.java)
                                        .putExtra("report_id", doc.id)
                                        .putExtra("sos_lat",   lat)
                                        .putExtra("sos_lon",   lon)
                                        .putExtra("sos_name",  userName)
                                )
                            }
                        }

                        // Dismiss button
                        val btnDismiss = TextView(this).apply {
                            text = "✓"
                            textSize = 16f
                            setTextColor(Color.parseColor("#30D158"))
                            setPadding(16, 0, 0, 0)
                            setOnClickListener {
                                lifecycleScope.launch {
                                    try { repository.markCompleted(doc) }
                                    catch (e: Exception) { Log.e("AdminDashboard", "Dismiss SOS error: ${e.message}") }
                                }
                            }
                        }
                        row.addView(btnDismiss)

                        // Divider
                        val divider = View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).also {
                                it.topMargin = 4
                            }
                            setBackgroundColor(Color.parseColor("#33FF3B30"))
                        }

                        b.sosRows.addView(row)
                        b.sosRows.addView(divider)
                    }
                    capSosListHeight()
                }
        }
    }

    private fun setupGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when {
            hour < 12 -> "Good morning"
            hour < 18 -> "Good afternoon"
            else      -> "Good evening"
        }
        val name = FirebaseRepository.currentUser?.displayName
            ?: FirebaseRepository.currentUser?.email?.substringBefore("@")
            ?: "Admin"
        b.tvAdminGreeting.text = "$greeting, $name"

        val dept = getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "—")
        b.tvDeptBadge.text = dept
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMap() {
        b.adminMapView.setTileSource(TileSourceFactory.MAPNIK)
        b.adminMapView.setMultiTouchControls(true)
        b.adminMapView.controller.setZoom(13.0)
        b.adminMapView.controller.setCenter(GeoPoint(14.5580, 121.0650)) // Taguig, until an incident or the admin's position moves it

        b.adminMapView.isTilesScaledToDpi = true
        
        b.adminMapView.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> b.adminScrollView.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP -> {
                    b.adminScrollView.requestDisallowInterceptTouchEvent(false)
                    view.performClick()
                }
            }
            false
        }
    }

    /** Shows about 3 SOS requests; with more, the list scrolls inside that height. */
    private fun capSosListHeight() {
        b.sosScroll.post {
            val lp = b.sosScroll.layoutParams
            val row = b.sosRows.getChildAt(0)
            val divider = b.sosRows.getChildAt(1)
            // Rows are added in pairs: the request, then its divider line
            val pairs = b.sosRows.childCount / 2
            lp.height = if (pairs > VISIBLE_INCIDENT_ROWS && row != null && divider != null && row.height > 0) {
                val gap = (divider.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0
                (row.height + divider.height + gap) * VISIBLE_INCIDENT_ROWS
            } else android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            b.sosScroll.layoutParams = lp
        }
    }

    /** Shows about 3 incident rows; with more, the list scrolls inside that height. */
    private fun capIncidentListHeight() {
        b.incidentScroll.post {
            val lp = b.incidentScroll.layoutParams
            val first = b.incidentListContainer.getChildAt(0)
            lp.height = if (b.incidentListContainer.childCount > VISIBLE_INCIDENT_ROWS && first != null && first.height > 0)
                first.height * VISIBLE_INCIDENT_ROWS
            else android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            b.incidentScroll.layoutParams = lp
        }
    }

    private fun loadDashboardData() {
        dashboardJob?.cancel()
        dashboardJob = lifecycleScope.launch {
            try {
                allSos = repository.getAllSos()
                allReports = repository.getAllReports()
                renderDashboard()
                refreshEtas()
            } catch (e: Exception) {
                Log.e("AdminDashboard", "Error loading dashboard: ${e.message}")
                b.tvAdminCurrentAddress.text = "Couldn't load incidents"
                b.adminMapView.invalidate()
            }
        }
    }

    /**
     * Counters, the "requesting help" rows and the map dots, drawn from the last fetched data.
     * No network call, so it is cheap to rerun when time passes (expiry) or the responder moves.
     */
    private fun renderDashboard() {
        run {
            try {
                val summary = DashboardSummary.from(
                    allSos = allSos,
                    allReports = allReports,
                    maxIncidents = MAX_LISTED_INCIDENTS,
                    responderLat = responderLat,
                    responderLon = responderLon,
                    etaSecByKey = etaByKey
                )

                b.tvImmediateCount.text  = summary.immediate.toString()
                b.tvRespondingCount.text = summary.responding.toString()
                b.tvCompletedCount.text  = summary.completed.toString()
                b.tvAdminCurrentAddress.text = "${summary.activeCount} active incidents"

                // "Requesting Help" rows: nearest to the responder first (see DashboardSummary)
                val combined = summary.incidents

                b.adminMapView.overlays.clear()
                // overlays.clear() detached the underlying Marker/Polyline objects — forget
                // them too, so a still-active SOS gets a freshly re-added marker/track below
                // instead of silently reusing one that's no longer on the map.
                sosSignalMarkers.clear()
                sosSignalTracks.clear()

                b.incidentListContainer.removeAllViews()
                b.incidentCard.visibility = if (combined.isEmpty()) View.GONE else View.VISIBLE
                if (combined.isNotEmpty()) {
                    combined.forEachIndexed { i, doc ->
                        run {
                            val row = ItemDashboardIncidentBinding.inflate(layoutInflater, b.incidentListContainer, false)

                            val isSosDoc = doc.isSos
                            val status   = doc.statusOrPending
                            val userName = doc.userName?.takeIf { it.isNotBlank() }
                                ?: doc.userId?.takeLast(9)
                                ?: doc.id.take(9)

                            // Prefix icon:  for SOS,  for active report responding
                            val icon = when {
                                isSosDoc && status == ReportStatus.PENDING    -> ""
                                isSosDoc && status == ReportStatus.RESPONDING -> ""
                                else                               -> ""
                            }
                            row.tvUserId.text  = "$icon $userName"
                            row.tvAddress.text = doc.address ?: "Location unavailable"
                            row.tvDept.text    = when {
                                isSosDoc -> "SOS"
                                else     -> doc.department ?: "—"
                            } + distanceSuffix(doc)

                            val ts = doc.timestamp
                            val ago = System.currentTimeMillis() - ts
                            row.tvTime.text = when {
                                ago < 60_000   -> "${ago / 1000}s"
                                ago < 3600_000 -> "${ago / 60_000}m"
                                else           -> "${ago / 3600_000}h"
                            }

                            row.root.setOnClickListener {
                                startActivity(
                                    Intent(this@AdminDashboardActivity, AdminTrackingActivity::class.java)
                                        .putExtra("report_id", doc.id)
                                        .putExtra("is_sos", isSosDoc)
                                )
                            }

                            val lat = doc.latitude
                            val lon = doc.longitude
                            if (doc.hasLocation && lat != null && lon != null) {
                                addDotToMap(lat, lon,
                                    title = if (isSosDoc) "SOS: $userName" else doc.typeLabel,
                                    docId = doc.id, reportIdx = i, isSos = isSosDoc,
                                    userId = doc.userId ?: "", sinceTimestamp = ts,
                                    type = doc.type?.raw ?: "")
                            }
                            b.incidentListContainer.addView(row.root)
                        }
                    }
                }
                capIncidentListHeight()
                b.adminMapView.invalidate()

            } catch (e: Exception) {
                Log.e("AdminDashboard", "Error loading dashboard: ${e.message}")
                b.tvAdminCurrentAddress.text = "Couldn't load incidents"
                b.adminMapView.invalidate()
            }
        }
    }

    /**
     * Plain colored-dot signal on the Home map — no routing/navigation here (that's what
     * Tracking is for), just a quick-glance indicator of what's active and where: red for
     * SOS, orange for fire, gray for anything else.
     */
    private fun addDotToMap(
        lat: Double, lon: Double, title: String,
        docId: String = "", reportIdx: Int = -1, isSos: Boolean = false,
        userId: String = "", sinceTimestamp: Long = 0L, type: String = ""
    ) {
        if (docId.isBlank()) return

        val pt = GeoPoint(lat, lon)
        val marker = sosSignalMarkers.getOrPut(docId) {
            Marker(b.adminMapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                b.adminMapView.overlays.add(this)
            }
        }
        marker.position = pt
        marker.title = title
        marker.icon = ContextCompat.getDrawable(this, dotDrawableFor(type, isSos))

        // Only an SOS leaves a movement trail worth showing — a fire/crime report is a fixed
        // location, not something to track a live position for.
        if (isSos && userId.isNotBlank()) drawSosTrack(docId, userId, sinceTimestamp)
    }

    private fun dotDrawableFor(type: String, isSos: Boolean): Int = when {
        isSos -> R.drawable.dot_map_red
        IncidentType.fromRaw(type) == IncidentType.FIRE -> R.drawable.dot_map_orange
        else -> R.drawable.dot_map_gray
    }

    /**
     * Draws the breadcrumb trail the SOS sender has left since pressing SOS, from the
     * per-user location_history LocationService already records independent of SOS state —
     * the SOS pin itself stays fixed at the press point and never moves.
     */
    private fun drawSosTrack(docId: String, userId: String, sinceTimestamp: Long) {
        val mySeq = (sosTrackRequestSeq[docId] ?: 0) + 1
        sosTrackRequestSeq[docId] = mySeq

        lifecycleScope.launch {
            try {
                val pts = repository.getLocationTrack(userId, sinceTimestamp).map { (lat, lon) -> GeoPoint(lat, lon) }

                // A newer reload already superseded this fetch, or the SOS is no longer
                // active (resolved / scrolled out) — drawing now would leave an orphaned
                // line with no incident behind it, so skip it.
                if (sosTrackRequestSeq[docId] != mySeq || !sosSignalMarkers.containsKey(docId)) return@launch
                if (pts.size < 2) return@launch

                sosSignalTracks[docId]?.let { b.adminMapView.overlays.remove(it) }
                val line = Polyline(b.adminMapView).apply {
                    setPoints(pts)
                    outlinePaint.color       = Color.parseColor("#FFAB00")
                    outlinePaint.strokeWidth = 6f
                    outlinePaint.pathEffect  = android.graphics.DashPathEffect(floatArrayOf(12f, 10f), 0f)
                }
                sosSignalTracks[docId] = line
                b.adminMapView.overlays.add(0, line) // under the SOS pin
                b.adminMapView.invalidate()
            } catch (e: Exception) {
                Log.w("AdminDashboard", "SOS track fetch failed: ${e.message}")
            }
        }
    }

    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_home
        b.adminBottomNav.setOnItemSelectedListener { AdminTabNavigator.switchTo(this, AdminTab.HOME, it.itemId) }
    }
}