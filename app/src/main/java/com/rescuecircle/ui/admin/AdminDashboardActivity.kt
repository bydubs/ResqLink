package com.rescuecircle.ui.admin

import com.rescuecircle.model.Agency
import com.rescuecircle.routing.graph.PlaceLabel
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminDashboardBinding
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.DashboardSummary
import com.rescuecircle.model.Report
import com.rescuecircle.model.latestOpenSosPerSender
import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.ui.admin.dashboard.DashboardEtas
import com.rescuecircle.ui.admin.dashboard.DashboardLists
import com.rescuecircle.ui.admin.dashboard.DashboardMap
import com.rescuecircle.ui.admin.dashboard.IncidentRow
import com.rescuecircle.ui.admin.dashboard.ResponderLocation
import com.rescuecircle.ui.admin.dashboard.SosRow
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint
import java.util.Calendar

/**
 * The responder's Home screen: counters, the SOS list, the "requesting help" list and a map.
 * This class wires it together; the parts live in `ui/admin/dashboard`: [DashboardLists] (drawing
 * the lists, with [SosRow]/[IncidentRow] saying what each row shows), [DashboardMap] (dots and
 * trails), [DashboardEtas] (road times for ranking) and [ResponderLocation] (own position).
 */
class AdminDashboardActivity : AppCompatActivity() {
    private companion object {
        /** Most incidents listed at all (the map still shows the same ones). */
        const val MAX_LISTED_INCIDENTS = 30
    }
    private lateinit var b: ActivityAdminDashboardBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var activeSosSubscription: Subscription? = null
    private var dashboardJob: Job? = null

    // Last fetched data, so lists can be redrawn (expiry, responder moved) without refetching.
    private var allSos: List<Report> = emptyList()
    private var allReports: List<Report> = emptyList()
    private var pendingSos: List<Report> = emptyList()

    // This responder's position, for nearest-first ordering; null until a fix (or without
    // location permission), in which case the lists stay newest-first.
    private val responder by lazy { ResponderLocation(this) }
    private val routing by lazy { RoutingService.create(applicationContext) }
    // Road time to each incident; empty until a request succeeds (or when offline), in which case
    // ranking uses straight-line estimates.
    private val etas = DashboardEtas()
    private var etaJob: Job? = null

    private lateinit var lists: DashboardLists
    private lateinit var dashMap: DashboardMap

    private val expiryHandler = Handler(Looper.getMainLooper())
    private val expiryTick = object : Runnable {
        override fun run() {
            renderSosList()
            renderDashboard()
            expiryHandler.postDelayed(this, Report.EXPIRY_CHECK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        b = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(b.root)

        refreshRole()
        dashMap = DashboardMap(b.adminMapView, this, repository, lifecycleScope)
        lists = DashboardLists(
            b, this,
            onSosTapped = { openSos(it) },
            onSosDismissed = { doc ->
                lifecycleScope.launch {
                    try { repository.markCompleted(doc) }
                    catch (e: Exception) { Log.e("AdminDashboard", "Dismiss SOS error: ${e.message}") }
                }
            },
            onIncidentTapped = { row ->
                startActivity(
                    Intent(this, AdminTrackingActivity::class.java)
                        .putExtra("report_id", row.doc.id)
                        .putExtra("is_sos", row.doc.isSos)
                )
            }
        )

        setupGreeting()
        setupMap()
        intent.getDoubleExtra("focus_lat", 0.0).takeIf { it != 0.0 }?.let {
            dashMap.focus(it, intent.getDoubleExtra("focus_lon", 0.0))
        }
        b.sosScroll.claimListDrags()
        b.incidentScroll.claimListDrags()
        loadDashboardData()
        startSosListener()
        startReportsListener()

        val seeAll = View.OnClickListener { startActivity(Intent(this, AdminReportsActivity::class.java)) }
        b.tvSeeAll.setOnClickListener(seeAll)
        b.tvSeeAllSos.setOnClickListener(seeAll)
        b.btnMenu.setOnClickListener { showMenu() }
        b.btnBell.setOnClickListener { showActiveRequests() }
        b.tileClosed.setOnClickListener {
            startActivity(Intent(this, AdminReportsActivity::class.java).putExtra(AdminReportsActivity.EXTRA_FILTER, "completed"))
        }
        b.tabSos.setOnClickListener { showList(sos = true) }
        b.tabIncidents.setOnClickListener { showList(sos = false) }
        b.tvExpandMap.setOnClickListener {
            startActivity(Intent(this, AdminLiveMapActivity::class.java))
        }

    }

    override fun onResume() {
        super.onResume()
        b.adminMapView.onResume()
        loadDashboardData()
        responder.start { renderSosList(); renderDashboard(); refreshEtas() }
        expiryHandler.postDelayed(expiryTick, Report.EXPIRY_CHECK_MS)
    }

    override fun onPause() {
        super.onPause()
        b.adminMapView.onPause()
        responder.stop()
        expiryHandler.removeCallbacks(expiryTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        sosSubscription?.cancel()
        reportsSubscription?.cancel()
        activeSosSubscription?.cancel()
    }

    // ─── Ranking and the distance/time shown on each row ──────────────────────

    /** [incidents] quickest to reach first, or unchanged while the responder's position is unknown. */
    private fun rankForResponder(incidents: List<Report>): List<Report> {
        val lat = responder.lat ?: return incidents
        val lon = responder.lon ?: return incidents
        return DashboardSummary.nearestFirst(incidents, lat, lon, etas.etaByKey)
    }

    /** " · 1.2 km · 4 min" after a row's text: distance when the position is known, plus road time when fetched. */
    private fun distanceSuffix(r: Report): String {
        val lat = responder.lat ?: return ""
        val lon = responder.lon ?: return ""
        val m = r.distanceFromM(lat, lon) ?: return ""
        val eta = etas.etaByKey[r.key]?.let { " · " + (if (etas.approximate) "~" else "") + RouteFormat.formatDuration(it) } ?: ""
        return " · " + RouteFormat.formatDistance(m) + eta
    }

    /** Asks for road times to the nearest incidents (see [DashboardEtas]) and redraws if they changed. */
    private fun refreshEtas() {
        val lat = responder.lat ?: return
        val lon = responder.lon ?: return
        etaJob?.cancel()
        etaJob = lifecycleScope.launch {
            val changed = etas.refresh(allSos + allReports + pendingSos, lat, lon, { routing.travelTimesApproximate }) { fromLat, fromLon, to ->
                routing.travelTimesFrom(fromLat, fromLon, to)
            }
            if (changed) { renderSosList(); renderDashboard() }
        }
    }

    // ─── Data and listeners ───────────────────────────────────────────────────

    /** A new (or completed) incident report reloads the dashboard, as an SOS already does. */
    private fun startReportsListener() {
        reportsSubscription?.cancel()
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("AdminDashboard", "Reports listener error: ${e.message}") }
        ) { loadDashboardData() }
        // Pending SOS alone misses an SOS completed while responding, which would leave Active behind Urgent
        activeSosSubscription?.cancel()
        activeSosSubscription = repository.observeActiveSos(
            onError = { e -> Log.e("AdminDashboard", "Active SOS listener error: ${e.message}") }
        ) { loadDashboardData() }
    }

    private fun startSosListener() {
        sosSubscription?.cancel()
        sosSubscription = repository.observePendingSos(
            onError = { e -> Log.e("AdminDashboard", "SOS listener error: ${e.message}") }
        ) { all ->
            pendingSos = AdminScope.filter(this, all).latestOpenSosPerSender()
            // Reload full dashboard so row list + all counters refresh
            loadDashboardData()
            renderSosList()
            refreshEtas()
        }
    }

    /** Reads the role and barangay the Command Center set on this admin; the lists reload if that changed what they show. */
    private fun refreshRole() {
        val uid = com.rescuecircle.utils.FirebaseRepository.currentUser?.uid ?: return
        lifecycleScope.launch {
            val info = try { com.rescuecircle.repository.FirestoreAccountRepository().getAccountInfo(uid) } catch (e: Exception) { return@launch }
            val before = AdminScope.isCommandCenter(this@AdminDashboardActivity) to AdminScope.barangay(this@AdminDashboardActivity)
            AdminScope.remember(this@AdminDashboardActivity, info)
            setupGreeting()
            if (before != (AdminScope.isCommandCenter(this@AdminDashboardActivity) to AdminScope.barangay(this@AdminDashboardActivity))) loadDashboardData()
        }
    }

    /** The requests the bell is about: the active ones the dashboard lists, nearest first. */
    private var activeNow: List<Report> = emptyList()

    /** The bell: a list of the active requests; tapping one opens it in Tracking. */
    private fun showActiveRequests() {
        val now = System.currentTimeMillis()
        NotificationSheet.show(this, "Notifications", activeNow.map { r ->
            val row = IncidentRow(r, "", now)
            Notice(if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department), row.heading,
                PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation }), row.timeText, r.isSos) {
                startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", r.id).putExtra("is_sos", r.isSos))
            }
        })
    }

    private fun loadDashboardData() {
        dashboardJob?.cancel()
        dashboardJob = lifecycleScope.launch {
            try {
                allSos = AdminScope.filter(this@AdminDashboardActivity, repository.getAllSos())
                allReports = AdminScope.filter(this@AdminDashboardActivity, repository.getAllReports())
                renderDashboard()
                refreshEtas()
            } catch (e: Exception) {
                Log.e("AdminDashboard", "Error loading dashboard: ${e.message}")
                b.tvAdminCurrentAddress.text = "Couldn't load incidents"
                b.adminMapView.invalidate()
            }
        }
    }

    // ─── Drawing ──────────────────────────────────────────────────────────────

    /**
     * The red SOS list at the top: pending requests that haven't expired, nearest to the responder
     * first. Redrawn from [pendingSos] without a network call, so it also runs on the expiry tick
     * and whenever the responder's position changes.
     */
    private fun renderSosList() {
        val now = System.currentTimeMillis()
        val docs = rankForResponder(pendingSos.filterNot { it.isExpired(now) })
        lists.showSos(docs.take(MAX_LISTED_INCIDENTS).map { SosRow(it, distanceSuffix(it), now) }, totalCount = docs.size)
    }

    /** Tap on an SOS row: zoom the map to it, mark it, and open Tracking for it. */
    private fun openSos(row: SosRow) {
        val lat = row.lat
        val lon = row.lon
        if (lat == null || lon == null) {
            // The sender had no GPS fix; Tracking can still follow their live position if they send one
            showTopMessage("${row.userName} sent this SOS without a GPS fix, so there is no location to show yet", long = true)
            startActivity(
                Intent(this, AdminTrackingActivity::class.java)
                    .putExtra("report_id", row.doc.id)
                    .putExtra("sos_name", row.userName)
            )
            return
        }
        dashMap.focus(lat, lon)
        dashMap.addDot(lat, lon, row.pinTitle, docId = row.doc.id, isSos = true,
            userId = row.doc.userId ?: "", sinceTimestamp = row.timestamp)
        dashMap.invalidate()
        startActivity(
            Intent(this, AdminTrackingActivity::class.java)
                .putExtra("report_id", row.doc.id)
                .putExtra("sos_lat", lat)
                .putExtra("sos_lon", lon)
                .putExtra("sos_name", row.userName)
        )
    }

    /**
     * Counters, the "requesting help" rows and the map dots, drawn from the last fetched data.
     * No network call, so it is cheap to rerun when time passes (expiry) or the responder moves.
     */
    private fun renderDashboard() {
        try {
            val summary = DashboardSummary.from(
                allSos = allSos,
                allReports = allReports,
                maxIncidents = MAX_LISTED_INCIDENTS,
                responderLat = responder.lat,
                responderLon = responder.lon,
                etaSecByKey = etas.etaByKey
            )

            b.tvUrgentCount.text = "%02d".format(summary.immediate)
            b.tvActiveCount.text = "%02d".format(summary.activeCount)
            b.tvClosedCount.text = "%02d".format(summary.completed)
            b.tvAdminCurrentAddress.text = "${summary.activeCount} active incidents"
            activeNow = summary.incidents
            b.bellDot.visibility = if (summary.activeCount > 0) View.VISIBLE else View.GONE

            // Incident rows: nearest to the responder first (see DashboardSummary)
            val now = System.currentTimeMillis()
            val rows = summary.incidents.map { IncidentRow(it, distanceSuffix(it), now) }

            dashMap.clear()
            lists.showIncidents(rows)
            rows.forEach { row ->
                val doc = row.doc
                val lat = doc.latitude
                val lon = doc.longitude
                if (doc.hasLocation && lat != null && lon != null) {
                    dashMap.addDot(lat, lon, title = row.pinTitle, docId = doc.id, isSos = doc.isSos,
                        userId = doc.userId ?: "", sinceTimestamp = doc.timestamp, type = doc.type?.raw ?: "")
                }
            }
            dashMap.invalidate()
        } catch (e: Exception) {
            Log.e("AdminDashboard", "Error loading dashboard: ${e.message}")
            b.tvAdminCurrentAddress.text = "Couldn't load incidents"
            b.adminMapView.invalidate()
        }
    }

    /** The header menu: where the admin opens Live tracking, Reports, Statistics and Settings. */
    private fun showMenu() {
        val menu = androidx.appcompat.widget.PopupMenu(
            androidx.appcompat.view.ContextThemeWrapper(this, R.style.ThemeOverlay_RescueCircle_DashMenu), b.btnMenu)
        // The icons are the bottom tabs' own (Statistics has none there), tinted white for the navy menu.
        buildList {
            add("Live tracking" to R.drawable.ic_map); add("Reports" to R.drawable.ic_menu_report)
            add("Statistics" to R.drawable.ic_stats); add("Settings" to R.drawable.ic_settings)
            add("Paste SOS code" to R.drawable.ic_sos)
            if (AdminScope.isCommandCenter(this@AdminDashboardActivity)) add("Command Center" to R.drawable.ic_profile)
        }.forEachIndexed { i, (title, icon) ->
            val white = androidx.core.graphics.drawable.DrawableCompat.wrap(
                androidx.core.content.ContextCompat.getDrawable(this, icon)!!.mutate())
            androidx.core.graphics.drawable.DrawableCompat.setTint(white, Color.WHITE)
            menu.menu.add(0, i, i, title).icon = white
        }
        menu.setForceShowIcon(true)
        menu.setOnMenuItemClickListener {
            if (it.title == "Paste SOS code") {
                startActivity(Intent(this, AdminReportsActivity::class.java).putExtra(AdminReportsActivity.EXTRA_PASTE_SOS, true))
                return@setOnMenuItemClickListener true
            }
            val screen = when (it.itemId) {
                0 -> AdminTrackingActivity::class.java
                1 -> AdminReportsActivity::class.java
                2 -> AdminStatisticsActivity::class.java
                5 -> CommandCenterActivity::class.java
                else -> AdminSettingsActivity::class.java
            }
            startActivity(Intent(this, screen))
            true
        }
        menu.show()
    }

    /** The "SOS report | Incident report" toggle: shows one list and highlights its tab. */
    private fun showList(sos: Boolean) {
        b.sosGroup.visibility = if (sos) View.VISIBLE else View.GONE
        b.incidentGroup.visibility = if (sos) View.GONE else View.VISIBLE
        listOf(b.tabSos to sos, b.tabIncidents to !sos).forEach { (tab, selected) ->
            tab.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else android.R.color.transparent)
            tab.setTextColor(if (selected) Color.WHITE else Color.BLACK)
        }
    }

    private fun setupGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when {
            hour < 12 -> "Good morning"
            hour < 18 -> "Good afternoon"
            else      -> "Good evening"
        }
        val name = AdminScope.name(this)
            ?: FirebaseRepository.currentUser?.displayName?.takeIf { it.isNotBlank() }
            ?: FirebaseRepository.currentUser?.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Admin"
        b.tvAdminGreeting.text = "$greeting, $name"

        val dept = getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "—")
        b.tvDeptBadge.text = dept
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMap() {
        b.adminMapView.setTileSource(MapConfig.tileSource)
        b.adminMapView.setMultiTouchControls(true)
        MapConfig.addAttribution(b.adminMapView)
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
}