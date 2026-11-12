package com.rescuecircle.ui.admin

import com.rescuecircle.routing.graph.PlaceLabel
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.rescuecircle.R
import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.databinding.ActivityAdminTrackingBinding
import com.rescuecircle.databinding.ItemIncidentPickerBinding
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.NavigationRequest
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.rescuecircle.model.Report
import com.rescuecircle.utils.ResponderText
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.model.ResponderOrder
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.RequestAlreadyCompleted
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.ui.admin.tracking.AdminGps
import com.rescuecircle.ui.admin.tracking.IncidentList
import com.rescuecircle.ui.admin.tracking.IncidentLoader
import com.rescuecircle.ui.admin.tracking.LiveIncidentLocation
import com.rescuecircle.ui.admin.tracking.RouteFetcher
import com.rescuecircle.ui.admin.tracking.RouteMode
import com.rescuecircle.ui.admin.tracking.RoutePlan
import com.rescuecircle.ui.admin.tracking.RouteSelection
import com.rescuecircle.ui.admin.tracking.TrackingIncident
import com.rescuecircle.ui.admin.tracking.TrackingMap
import com.rescuecircle.ui.admin.dashboard.ResponderLocation
import com.rescuecircle.utils.GeoUtils
import com.rescuecircle.utils.shouldSuggestWalkMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint

/**
 * Lets a responder pick an active incident, see where it is and how to get there, and start
 * navigation. This class wires the screen together; the parts live in `ui/admin/tracking`:
 * [IncidentLoader]/[IncidentList] (what's listed), [RouteSelection] (which route is shown),
 * [RouteFetcher]/[RoutePlan] (finding routes and describing them), [TrackingMap] (drawing),
 * [AdminGps] (own position) and [LiveIncidentLocation] (following the reporter).
 */
class AdminTrackingActivity : LocationAwareAdminActivity() {
    private companion object {
        /** Walk-mode suggestion re-arms once the responder is this far from the incident again. */
        const val WALK_MODE_REARM_M = 30.0
        /** Cards visible at once in the incident list; more scroll. */
        const val VISIBLE_PICKER_CARDS = 3
        /** Within this many metres of the incident a road route only loops around, so the direct line is shown instead. */
        const val NEAR_ROAD_ROUTE_M = 60.0
    }
    private lateinit var b: ActivityAdminTrackingBinding

    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private val incidentLoader by lazy { IncidentLoader(repository, visibleNow = { AdminScope.visible(this) }) }
    private val routeFetcher by lazy { RouteFetcher(RoutingService.create(applicationContext)) }
    private val live by lazy { LiveIncidentLocation(repository, lifecycleScope) }
    private lateinit var gps: AdminGps
    private lateinit var map: TrackingMap
    private val selection = RouteSelection()

    // Loaded incident list (reports + sos)
    private val incidents = mutableListOf<TrackingIncident>()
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

    // The routes found for the selected incident, null until fetched (and while being re-fetched)
    private var plan: RoutePlan? = null
    // True while walk mode is being suggested for the selected incident (responder < 15 m away):
    // the direct line is then a walking line, not the emergency drive-through-traffic route.
    private var shownSteps: List<String> = emptyList()
    private var walkSuggested = false
    private var isFetchingRoute = false
    // The incident+destination a route was last fetched automatically for, so a failed or
    // empty result isn't retried on every location update. Selecting the incident again retries.
    private var autoRouteKey: String? = null

    /** True while the map fills the screen (the Figma "map expanded" frame). */
    private var mapExpanded = false

    private var adminUpdatesStarted = false
    // Where the responder was when the list was last ordered nearest-first, so small GPS jitter
    // doesn't keep reshuffling the cards
    private var rankedAt: Pair<Double, Double>? = null

    // Drops requests that pass their 95 minutes while the screen is open, as the dashboard does
    private val expiryHandler = Handler(Looper.getMainLooper())
    private val expiryTick = object : Runnable {
        override fun run() {
            dropExpired()
            expiryHandler.postDelayed(this, Report.EXPIRY_CHECK_MS)
        }
    }

    override val locationOffMessage = "Turn on Location to see your position and get routes to incidents."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        // Asked here, not in Respond: Respond opens the navigation screen at once and would take the dialog down with it.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.SEND_SMS), 5502)
        b = ActivityAdminTrackingBinding.inflate(layoutInflater)
        setContentView(b.root)

        gps = AdminGps(LocationServices.getFusedLocationProviderClient(this))
        map = TrackingMap(b.trackingMapView, this)

        setupMap()
        b.pickerScroll.claimListDrags()
        setupButtons()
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
            gps.seedLastKnown { map.showAdmin(gps.lat, gps.lon); reRankIncidents() }
            gps.start {
                map.showAdmin(gps.lat, gps.lon)
                reRankIncidents()
                tryAutoRoute()   // the first GPS fix may be what the selected incident was waiting for
                checkWalkModeProximity()
            }
        }
    }

    // ─── Incident list ────────────────────────────────────────────────────────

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
                // The list is filtered by this admin's barangay and assignments, which the Command Center can change at any time
                AdminScope.refresh(this@AdminTrackingActivity)
                val list = incidentLoader.load(
                    forcedId = intent.getStringExtra("report_id"),
                    dashboardLat = intent.getDoubleExtra("sos_lat", 0.0),
                    dashboardLon = intent.getDoubleExtra("sos_lon", 0.0)
                )
                incidents.clear()
                incidents.addAll(rankedForResponder(list, pinnedId = intent.getStringExtra("report_id")))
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

    /** [list] nearest the responder first once there is a GPS fix; otherwise as given (newest first). */
    private fun rankedForResponder(list: List<TrackingIncident>, pinnedId: String? = null): List<TrackingIncident> {
        if (!gps.hasFix) return list
        rankedAt = gps.lat to gps.lon
        return ResponderOrder.nearestFirst(list, gps.lat, gps.lon, pinnedId) { it.report }
    }

    /**
     * Re-orders the cards when the responder's position first arrives or has moved a good way,
     * keeping the selected incident selected (and its route as it is) — only the cards move.
     */
    private fun reRankIncidents() {
        if (!gps.hasFix || incidents.size < 2) return
        val at = rankedAt
        if (at != null && GeoUtils.distanceMeters(at.first, at.second, gps.lat, gps.lon) < ResponderLocation.RERANK_DISTANCE_M) return
        val before = incidents.map { it.docId }
        val ranked = rankedForResponder(incidents.toList())
        if (ranked.map { it.docId } == before) return
        incidents.clear()
        incidents.addAll(ranked)
        renderPickers()
        selectedIdx = incidents.indexOfFirst { it.docId == selectedDocId }
        highlightPicker(selectedIdx)
    }

    /** Removes incidents that have just expired from the list, keeping the rest as they are. */
    private fun dropExpired() {
        val kept = IncidentList.withoutExpired(incidents, System.currentTimeMillis())
        if (kept.size == incidents.size) return
        incidents.clear()
        incidents.addAll(kept)
        populatePickers()
    }

    /** Replace the "Jessica Smith" placeholder with an empty / waiting state */
    private fun clearDetailCard() {
        b.tvSelectedLabel.text = "SELECTED: —"
        b.tvTrackName.text     = "No incident selected"
        b.tvTrackMeta.text     = "Select an active incident above"
        b.tvTrackUnit.text     = "—"
        b.tvTrackEta.text      = "—"
        b.etaChip.visibility   = View.GONE
        b.tvTrackDist.text     = "—"
        b.tvIncidentAddress.text = ""
        updateCallRow()
    }

    /** Nothing selected: no card highlighted, empty detail card, no route or pin on the map. */
    private fun showNoSelection() {
        selectedIdx = -1
        selectedDocId = null
        live.stop()
        highlightPicker(-1)
        clearDetailCard()
        clearRoutes()
        // The pin (and destination) belonged to the incident that is no longer selected
        map.hideDestination()
        destLat = 0.0
        destLon = 0.0
        b.tvIncidentAddress.text = ""
    }

    /** One card per incident in a list that shows about 3 and scrolls for the rest. */
    private fun renderPickers() {
        b.pickerContainer.removeAllViews()
        pickerCards.clear()
        incidents.forEachIndexed { i, item ->
            val card = ItemIncidentPickerBinding.inflate(layoutInflater, b.pickerContainer, false)
            card.tvPickerName.text = item.userName
            card.tvPickerAddr.text = item.pickerSubtitle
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

        // Nothing is selected automatically (see IncidentList.initialSelection)
        val forced = intent.getStringExtra("report_id")
        val idx = IncidentList.initialSelection(incidents, forced, selectedDocId)
        if (forced != null) intent.removeExtra("report_id")
        if (idx >= 0) selectIncidentAt(idx) else showNoSelection()
    }

    private fun selectIncidentAt(idx: Int) {
        val item = incidents.getOrNull(idx) ?: return
        selectedIdx = idx
        selectedDocId = item.docId

        highlightPicker(idx)

        // Detail card
        b.tvSelectedLabel.text = item.selectedLabel()
        b.tvTrackName.text = item.title
        b.tvTrackMeta.text = item.metaText(System.currentTimeMillis())
        b.tvTrackUnit.text = item.unit.ifBlank { "—" }
        b.tvTrackEta.text  = "—"
        b.etaChip.visibility = View.GONE
        b.tvTrackDist.text = "—"
        b.tvIncidentAddress.text = item.address
        updateCallRow()

        // Update destination on map only when we have valid coordinates
        if (item.lat != 0.0 && item.lon != 0.0) {
            destLat = item.lat
            destLon = item.lon
            map.setDestination(destLat, destLon, item.pinTitle, recenter = true)
        } else {
            // No valid location — remove stale marker, reset dest so we never route to a
            // previous incident's coordinates, don't move map
            destLat = 0.0
            destLon = 0.0
            map.hideDestination()
            b.tvIncidentAddress.text = "Location not yet available"
        }

        clearRoutes()

        // An SOS follows the person; a report keeps the spot they gave (possibly pinned away from where they stand)
        live.start(item.docId, item.isSos) { if (item.isSos || (destLat == 0.0 && destLon == 0.0)) onReporterMoved(it) }

        autoRouteKey = null   // every (re)selection gets its own automatic route, e.g. after a reload
        tryAutoRoute()
    }

    // ─── Live reporter position ───────────────────────────────────────────────

    private fun onReporterMoved(loc: LiveLocation) {
        val moved = if (destLat != 0.0 || destLon != 0.0)
            GeoUtils.distanceMeters(destLat, destLon, loc.latitude, loc.longitude) else Double.MAX_VALUE
        destLat = loc.latitude; destLon = loc.longitude
        map.setDestination(destLat, destLon, "${loc.userName} (±${loc.accuracy.toInt()}m)", recenter = false)

        // Re-route automatically if a route is already shown and the user moved enough to make it stale.
        if (plan != null && !isFetchingRoute && moved > 30.0) {
            fetchRoutes()
        } else {
            tryAutoRoute()   // the incident's location may only just have arrived
        }
    }

    // ─── Map setup ───────────────────────────────────────────────────────────

    private fun setupMap() {
        b.trackingMapView.setTileSource(MapConfig.tileSource)
        b.trackingMapView.setMultiTouchControls(true)
        MapConfig.addAttribution(b.trackingMapView)
        b.trackingMapView.controller.setZoom(14.0)
        // Don't center on hardcoded coords — wait for real incident to load
        b.trackingMapView.controller.setCenter(GeoPoint(14.5458, 121.0696)) // the middle of Pateros, until an incident is selected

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
        // The incident pin is added later in selectIncidentAt() once real coordinates are known
        b.trackingMapView.invalidate()
    }

    private fun showMessage(msg: String, long: Boolean = false) = showTopMessage(b.root, msg, long)

    // ─── Buttons ──────────────────────────────────────────────────────────────

    private fun setupButtons() {

        b.btnMainRoute.setOnClickListener { applySelection(selection.toggleRoad()) }
        b.tvRouteSteps.setOnClickListener { showDirections() }
        b.btnEmergencyRoute.setOnClickListener {
            if (emergencyOutOfCoverage()) {
                showMessage("Outside the built-in road map: the emergency route isn't available here, use the road route.", long = true)
                return@setOnClickListener
            }
            applySelection(selection.toggleDirect(), warnIfDirect = true)
        }

        b.btnRespondNow.setOnClickListener { respondNow() }

        setupMenu()
        AdminNav.bind(this, b.adminNav, AdminTab.TRACKING, 0xFF1D2026.toInt())
        paintStatusBar(0xFF191F27.toInt())   // the top of this screen's background
        b.btnExpandMap.setOnClickListener { setMapExpanded(!mapExpanded) }
        b.btnZoomIn.setOnClickListener { b.trackingMapView.controller.zoomIn() }
        b.btnZoomOut.setOnClickListener { b.trackingMapView.controller.zoomOut() }
        b.btnLocateMe.setOnClickListener {
            if (gps.hasFix) b.trackingMapView.controller.animateTo(GeoPoint(gps.lat, gps.lon))
            else showMessage("Your position isn't known yet")
        }
        b.btnCallReporter.setOnClickListener {
            val number = incidents.getOrNull(selectedIdx)?.victimContact?.takeIf { it.isNotBlank() } ?: return@setOnClickListener
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
        }
        // Back first closes the expanded map, then leaves the screen
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mapExpanded) setMapExpanded(false) else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
    }

    /** The map fills the screen above the figures (header, list and request card hide), or goes back. */
    private fun setMapExpanded(on: Boolean) {
        mapExpanded = on
        val gone = if (on) View.GONE else View.VISIBLE
        b.trkHeader.visibility = gone
        b.trkListBox.visibility = gone
        b.trkRequestCard.visibility = gone
        b.mapContainer.layoutParams = b.mapContainer.layoutParams.apply {
            height = if (on) (resources.displayMetrics.heightPixels * 0.62).toInt() else (260 * resources.displayMetrics.density).toInt()
        }
        b.btnExpandMap.setImageResource(if (on) R.drawable.ic_trk_collapse else R.drawable.ic_trk_expand)
        val tools = if (on) View.VISIBLE else View.GONE
        listOf(b.btnZoomIn, b.btnZoomOut, b.btnLocateMe).forEach { it.visibility = tools }
        b.trkBottom.setBackgroundResource(if (on) R.drawable.bg_trk_sheet else 0)
        b.root.setBackgroundResource(R.drawable.bg_archive)
        updateCallRow()
        b.trackingMapView.post { b.trackingMapView.invalidate() }
    }

    /** The request's name, number and call button, shown above the figures only while the map is expanded. */
    private fun updateCallRow() {
        val item = incidents.getOrNull(selectedIdx)
        b.trkCallRow.visibility = if (mapExpanded && item != null) View.VISIBLE else View.GONE
        b.tvSheetName.text = item?.userName.orEmpty()
        b.tvSheetPhone.text = item?.victimContact.orEmpty()
        b.btnCallReporter.visibility = if (item?.victimContact?.isNotBlank() == true) View.VISIBLE else View.GONE
    }

    /** The bottom tabs are gone from this screen, so the header menu leads to the other admin screens. */
    /** The header menu, a side panel: Home, Statistics and Settings (Reports is in the bottom bar). */
    private fun setupMenu() = AdminMenu.bind(this, b.adminDrawer, b.btnTrkMenu, b.menuPanel,
        hide = setOf(AdminMenu.Item.PASTE, AdminMenu.Item.COMMAND)) { item ->
        when (item) {
            AdminMenu.Item.STATS -> startActivity(Intent(this, AdminStatisticsActivity::class.java))
            else -> AdminTabNavigator.switchTo(this, AdminTab.TRACKING, when (item) {
                AdminMenu.Item.HOME -> AdminTab.HOME.menuId
                else -> AdminTab.SETTINGS.menuId
            })
        }
    }

    /**
     * Tells the sender of an SOS that came in by text, who may be offline and cannot see the app's status, that help is coming:
     * the responder's first name and the route's ETA. Once per SOS; the sender's own screen covers an online one.
     */
    /** This admin's first name for the texts: the account's, else the stored one from the admins list; null when there is none. */
    private fun responderFirstName(): String? =
        (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.displayName?.takeIf { it.isNotBlank() } ?: AdminScope.name(this))
            ?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }

    private fun textSenderOnTheWay(report: Report, etaSec: Double) {
        val number = ResponderText.numberFor(report) ?: return
        val prefs = getSharedPreferences("admin_prefs", MODE_PRIVATE)
        val done = prefs.getStringSet("eta_texted", emptySet()).orEmpty()
        if (report.key in done) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Texting is not allowed, so the sender is not told you are coming", Toast.LENGTH_LONG).show()
            return
        }
        // The account may have no name of its own; the admin's name from their Firestore document is what the dashboard greets them with
        val first = responderFirstName()
        // Marked done only when the text was handed over, so a failed one is tried again on the next Respond.
        if (SmsHelper.sendSms(this, number, ResponderText.message(report.userName, first, etaSec)))
            prefs.edit().putStringSet("eta_texted", done + report.key).apply()
    }

    private fun respondNow() {
        val current = plan
        val result = when (selection.mode) {
            RouteMode.MAIN      -> current?.main
            RouteMode.ALT       -> current?.alt
            RouteMode.EMERGENCY -> current?.direct
        }
        val item = incidents.getOrNull(selectedIdx)
        if (item == null) {
            showMessage("Select an incident first")
            return
        }
        if (result == null) {
            showMessage("The route is still loading")
            return
        }
        // Mark as responding in Firestore so the user sees "Incoming Responder"
        val adminName = com.google.firebase.auth.FirebaseAuth.getInstance()
            .currentUser?.displayName?.takeIf { it.isNotBlank() }
            ?: AdminScope.name(this)
            ?: getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", null)?.takeIf { it.isNotBlank() }
            ?: "Responder"
        lifecycleScope.launch {
            try {
                repository.markResponding(item.report, adminName, gps.lat, gps.lon)
                textSenderOnTheWay(item.report, result.durationSec)
            }
            catch (e: RequestAlreadyCompleted) { showMessage("That request is already completed") }
            catch (e: Exception) { Log.e("AdminTracking", "Respond update failed: ${e.message}") }
        }
        startActivity(Intent(this, AdminNavigationActivity::class.java).apply {
            putExtra(NavigationRequest.EXTRA_KEY, NavigationRequest(
                destLat = destLat,
                destLon = destLon,
                adminLat = gps.lat,
                adminLon = gps.lon,
                routePoints = result.points,
                distanceM = result.distanceM,
                durationSec = result.durationSec,
                docId = item.docId,
                isSos = item.isSos,
                userId = live.userId ?: "",
                // Walk mode (< 15 m) uses the direct line but not the emergency-drive behaviour;
                // Navigation then switches to walking on its own
                isEmergencyDirect = selection.mode == RouteMode.EMERGENCY && !walkSuggested,
                sinceMs = item.timestamp,
                replyNumber = ResponderText.numberFor(item.report),
                senderName = item.report.userName,
                responderFirst = responderFirstName()
            ))
        })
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
        if (!gps.hasFix || !isLocationServicesEnabled()) return
        if (isFetchingRoute || plan != null) return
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
        if (plan == null || (destLat == 0.0 && destLon == 0.0)) return
        val dist = GeoUtils.distanceMeters(gps.lat, gps.lon, destLat, destLon)
        if (walkSuggested) {
            if (dist > WALK_MODE_REARM_M) walkSuggested = false
        } else if (shouldSuggestWalkMode(dist)) {
            suggestWalkMode(dist)
        }
    }

    private fun fetchRoutes(auto: Boolean = false) {
        // Guard: destination must be valid (incident must have a GPS fix)
        if (destLat == 0.0 && destLon == 0.0) {
            if (!auto) showMessage("Incident location not yet available.\nWait for the user's GPS to report.", long = true)
            return
        }
        // Location may have been toggled off mid-session — ask again rather than routing blind.
        if (!isLocationServicesEnabled()) {
            if (!auto) promptEnableLocationServices()
            return
        }
        if (isFetchingRoute) return
        isFetchingRoute = true
        val forDoc = selectedDocId   // the incident this route is for; the list can change while it is being found

        clearRoutes()
        b.tvRouteInfo.text = "Finding the route…"
        b.tvRouteInfo.visibility = View.VISIBLE

        lifecycleScope.launch {
            // Get a fresh fix before routing so Point A is never a stale/default location.
            gps.refresh()
            // Nothing (or another incident) is selected now: drop this search instead of drawing a route for nothing
            if (selectedDocId == null || selectedDocId != forDoc) { isFetchingRoute = false; return@launch }

            if (!gps.hasFix) {
                if (!auto) showMessage("Waiting for your GPS fix — try again in a moment.", long = true)
                b.tvRouteInfo.visibility = View.GONE
                isFetchingRoute = false
                return@launch
            }

            // Show the bundled map's route straight away; the live route replaces it when it arrives
            val preview = routeFetcher.preview(gps.lat, gps.lon, destLat, destLon)
            if (preview != null) showPlan(preview, preview = true)
            val wasEmergency = preview != null && selection.mode == RouteMode.EMERGENCY
            val found = routeFetcher.fetch(gps.lat, gps.lon, destLat, destLon)
            if (selectedDocId == null || selectedDocId != forDoc) { clearRoutes(); isFetchingRoute = false; return@launch }
            if (preview != null) clearRoutes()
            showPlan(found)
            if (wasEmergency) applySelection(selection.selectDirect())
            // Already right there: suggest walking instead of following a road route
            // (measured in a straight line: the emergency route now follows roads and can be longer)
            val straightM = com.rescuecircle.utils.GeoUtils.distanceMeters(gps.lat, gps.lon, destLat, destLon)
            if (shouldSuggestWalkMode(straightM) || straightM <= NEAR_ROAD_ROUTE_M) {
                // So close that a road route only loops round the block: show just the direct line
                map.hideRoadRoutes()
                suggestWalkMode(straightM)
            }
            isFetchingRoute = false
        }
    }

    /** Draws [found] and shows its figures. A [preview] says it is still looking for the live route. */
    private fun showPlan(found: RoutePlan, preview: Boolean = false) {
        plan = found
        found.main?.let { map.drawRoute(it.points, RouteMode.MAIN) }
        found.alt?.let { map.drawRoute(it.points, RouteMode.ALT) }
        map.drawRoute(found.direct.points, RouteMode.EMERGENCY)
        selection.routesLoaded(
            main = found.main != null, alt = found.alt != null, direct = true,
            recommended = found.recommendedRoad
        )

        val info = found.infoText(System.currentTimeMillis())
        if (info != null) {
            b.tvRouteInfo.text = if (preview) "$info\nChecking for a live route…" else info
            b.tvRouteInfo.visibility = View.VISIBLE
            b.routeSelectorRow.visibility = View.VISIBLE
            applySelection(if (found.preferAlt) selection.selectAlt() else selection.selectMain())
        } else {
            showMessage("Road route unavailable — only the emergency route can be used.", long = true)
            b.tvRouteInfo.visibility = View.GONE
            b.routeSelectorRow.visibility = View.VISIBLE
            applySelection(selection.selectDirect(), warnIfDirect = true)
        }
    }

    // ─── Route buttons ────────────────────────────────────────────────────────
    // Two buttons: one that flips between the main and the alternate road route, and one for the
    // direct line. Pressing the direct line again goes back to the road route you had.

    /**
     * Shows the outcome of a [RouteSelection] change: the message if that route isn't available,
     * otherwise the newly selected route brought forward, with its figures and button styles.
     * The direct line warns each time it's picked ([warnIfDirect]) — it is not turn-by-turn
     * guidance; the responder follows it using their own judgment and only deviates from traffic
     * rules where legally permitted (lights & sirens).
     */
    private fun applySelection(result: RouteSelection.Result, warnIfDirect: Boolean = false) {
        if (result is RouteSelection.Result.Unavailable) { showMessage(result.message); return }
        map.emphasise(selection.mode)
        updateRouteButtons()
        showRouteFigures(when (selection.mode) {
            RouteMode.MAIN -> plan?.main
            RouteMode.ALT -> plan?.alt
            RouteMode.EMERGENCY -> plan?.direct
        })
        if (warnIfDirect && selection.mode == RouteMode.EMERGENCY) {
            showMessage("Emergency route selected — it follows the roads but ignores one-ways and turn " +
                "rules. Only break them where legally permitted (lights & sirens).", long = true)
        }
    }

    /** Responder is already very close: suggest walking straight to the point instead of routing. */
    private fun suggestWalkMode(distanceM: Double) {
        walkSuggested = true
        applySelection(selection.selectDirect())
        val msg = "Only ${distanceM.toInt()} m away — walk mode suggested. Follow the direct line."
        b.tvRouteInfo.text = msg
        b.tvRouteInfo.visibility = View.VISIBLE
        showMessage(msg, long = true)
    }

    /** True when there is a road route but the emergency route is only a straight line (the trip is outside the built-in map). */
    private fun emergencyOutOfCoverage() = plan?.let { it.main != null && !it.emergencyOnRoads } == true

    /** Labels and colours for the two route buttons, from the current selection. */
    private fun updateRouteButtons() {
        val direct = selection.mode == RouteMode.EMERGENCY
        val alt = selection.roadShown == RouteMode.ALT
        val (label, color) = if (alt) "Alt route" to "#2196F3" else "Main route" to "#1E6BFF"
        b.btnMainRoute.text = label + if (selection.roadButtonRecommended) " ★" else ""
        if (direct) setRouteButtonUnselected(b.btnMainRoute, color) else setRouteButtonSelected(b.btnMainRoute, color)
        if (direct) setRouteButtonSelected(b.btnEmergencyRoute, "#FF6D00") else setRouteButtonUnselected(b.btnEmergencyRoute, "#FF6D00")
        if (emergencyOutOfCoverage()) {
            // Greyed out like a disabled button: tapping it only says why
            b.btnEmergencyRoute.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#30343C"))
            b.btnEmergencyRoute.setTextColor(Color.parseColor("#6B7280"))
            b.btnEmergencyRoute.alpha = 0.6f
        } else b.btnEmergencyRoute.alpha = 1f
    }

    /** ETA and distance for the route that is currently shown. */
    private fun showRouteFigures(route: com.rescuecircle.model.RouteResult?) {
        route ?: return
        b.tvTrackEta.text  = RouteFormat.formatDuration(route.durationSec)
        b.etaChip.visibility = View.VISIBLE
        b.tvTrackDist.text = RouteFormat.formatDistance(route.distanceM)
        shownSteps = route.steps
        b.tvRouteSteps.visibility = if (shownSteps.isEmpty()) View.GONE else View.VISIBLE
    }

    /** The shown route's directions as a list: "After 350 m, turn left", … */
    private fun showDirections() {
        if (shownSteps.isEmpty()) return
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Directions")
            .setItems(shownSteps.mapIndexed { i, step -> "${i + 1}. $step" }.toTypedArray(), null)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun setRouteButtonSelected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(colorHex))
        btn.setTextColor(Color.WHITE)
    }

    private fun setRouteButtonUnselected(btn: com.google.android.material.button.MaterialButton, colorHex: String) {
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#30343C"))
        btn.setTextColor(Color.parseColor(colorHex))
        btn.strokeWidth = 0
    }

    private fun clearRoutes() {
        map.clearRoutes()
        plan = null
        selection.reset()
        walkSuggested = false
        b.tvRouteInfo.visibility      = View.GONE
        b.tvRouteSteps.visibility     = View.GONE
        shownSteps = emptyList()
        b.routeSelectorRow.visibility = View.GONE
    }

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    override fun onStart() {
        super.onStart()
        // Update the list when a report or SOS comes in, is taken, or is completed. The first
        // snapshot of each listener just repeats what onResume already loads, so skip it.
        var reportsReady = false
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.w("AdminTracking", "Reports listener error: ${e.message}") }
        ) { if (reportsReady || incidents.isEmpty()) loadIncidents(); reportsReady = true }
        var sosReady = false
        sosSubscription = repository.observeActiveSos(
            onError = { e -> Log.w("AdminTracking", "SOS listener error: ${e.message}") }
        ) { if (sosReady || incidents.isEmpty()) loadIncidents(); sosReady = true }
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
        expiryHandler.postDelayed(expiryTick, Report.EXPIRY_CHECK_MS)
    }
    override fun onPause() {
        super.onPause()
        b.trackingMapView.onPause()
        expiryHandler.removeCallbacks(expiryTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        gps.stop()
        live.stop()
    }
}
