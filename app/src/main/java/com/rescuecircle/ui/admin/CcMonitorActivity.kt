package com.rescuecircle.ui.admin

import android.os.Bundle
import android.view.View
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCcMonitorBinding
import com.rescuecircle.databinding.ItemCcbCaseBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.Areas
import com.rescuecircle.model.Report
import com.rescuecircle.model.latestOpenPerSender
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.AgeText
import com.rescuecircle.utils.FirebaseRepository
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Job
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import java.util.Date

/**
 * The Command Center's live monitor: every active SOS and incident on one map (red = SOS, amber = incident,
 * boxes = barangays, grey with no admin, blue Pateros, red Taguig) and the same cases listed below, kept current by the same listeners as
 * [AdminLiveMapActivity]. Tapping a case opens the Command Center page for it (see [CcExtras.screenFor]).
 */
class CcMonitorActivity : AppCompatActivity() {
    private enum class Show { ALL, SOS, INCIDENT }

    private lateinit var b: ActivityCcMonitorBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var loadJob: Job? = null
    /** A barangay's box on the map: where it is, its colour (grey: no admin, blue: Pateros, red: Taguig) and its name and admins. */
    private class Box(val at: GeoPoint, val color: Int, val title: String)
    private var boxes: List<Box> = emptyList()
    private var active: List<Report> = emptyList()
    private var show = Show.ALL
    private var lastUpdated = 0L
    /** The map frames the cases once, on the first data; after that the admin's own panning stays. */
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { showUpdated(); handler.postDelayed(this, 30_000L) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The Command Center's screen: a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        b = ActivityCcMonitorBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.swipe.onPull { reloadBoxes() }

        b.ccbMap.setTileSource(MapConfig.tileSource)
        b.ccbMap.setMultiTouchControls(true)
        b.ccbMap.isTilesScaledToDpi = true
        MapConfig.addAttribution(b.ccbMap)
        b.ccbMap.controller.setZoom(14.0)
        b.ccbMap.controller.setCenter(GeoPoint(14.5458, 121.0696))   // the middle of Pateros; the map stays here, cases are not zoomed to

        CcNav.bind(this, b.ccNav, CcNav.Tab.LIVE_MAP, 0xFF15171C.toInt())
        paintStatusBar(0xFF1D2026.toInt())   // the top of this screen's background
        CcMenu.bind(this, b.ccDrawer, b.btnMenu, b.menuPanel) { CcAdmins(this).show() }
        b.chipAll.setOnClickListener { show = Show.ALL; render() }
        b.chipSos.setOnClickListener { show = Show.SOS; render() }
        b.chipInc.setOnClickListener { show = Show.INCIDENT; render() }

        // The barangay boxes change rarely, so one read is enough
        reloadBoxes()
    }

    override fun onResume() {
        super.onResume()
        if (!::b.isInitialized) return
        b.ccbMap.onResume()
        // No direct load(): both listeners fire once on subscribe
        sosSubscription = repository.observeActiveSos(
            onError = { e -> Log.e("CcMonitor", "SOS listener error: ${e.message}") }
        ) { load() }
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("CcMonitor", "Reports listener error: ${e.message}") }
        ) { load() }
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        if (!::b.isInitialized) return
        b.ccbMap.onPause()
        sosSubscription?.cancel()
        reportsSubscription?.cancel()
        loadJob?.cancel()
        handler.removeCallbacks(tick)
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            delay(RELOAD_DEBOUNCE_MS)   // the listeners fire together on subscribe; only the last one loads
            try {
                val now = System.currentTimeMillis()
                active = (repository.getActiveSos() + repository.getActiveReports())
                    .filter { it.status?.isActive == true && !it.isExpired(now) }   // an unattended request past its time is not an active case
                    .let { all -> all.filter { it.isSos }.latestOpenPerSender() + all.filter { !it.isSos }.latestOpenPerSender() }
                lastUpdated = now
                showUpdated()
                render()
            } catch (e: Exception) {
                Log.e("CcMonitor", "Error loading cases: ${e.message}")
                b.tvUpdated.text = "Couldn't load cases"
            }
        }
    }

    /** "Updated just now", then "Updated 3:42 PM" once the data is a minute old. */
    private fun showUpdated() {
        if (lastUpdated == 0L) return
        b.tvUpdated.text = if (System.currentTimeMillis() - lastUpdated < 60_000L) "Updated just now"
            else "Updated " + DateFormat.getTimeFormat(this).format(Date(lastUpdated))
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val sos = active.count { it.isSos }
        b.chipAll.text = "All ${active.size}"; b.chipSos.text = "SOS $sos"; b.chipInc.text = "Incident ${active.size - sos}"
        listOf(b.chipAll to Show.ALL, b.chipSos to Show.SOS, b.chipInc to Show.INCIDENT).forEach { (chip, which) ->
            val on = which == show
            chip.setBackgroundResource(if (on) R.drawable.bg_ccb_chip_on else R.drawable.bg_ccb_chip_off)
            chip.setTextColor(ContextCompat.getColor(this, if (on) R.color.ccb_ink else R.color.ccb_text))
        }
        val shown = active.filter { show == Show.ALL || (show == Show.SOS) == it.isSos }
            .sortedWith(compareByDescending<Report> { it.isSos }.thenByDescending { it.timestamp })
        drawMap(shown)
        drawList(shown, now)
    }

    private fun open(r: Report) {
        val screen = CcExtras.screenFor(r, FirebaseRepository.currentUser?.uid)
        if (screen != CcMonitorActivity::class.java) startActivity(CcExtras.intent(this, screen, r))
        else if (r.hasLocation) b.ccbMap.controller.animateTo(GeoPoint(r.latitude!!, r.longitude!!))   // already here: show its pin
    }

    private fun reloadBoxes() {
        lifecycleScope.launch {
            boxes = try { withTimeoutOrNull(5000) { loadBoxes() } ?: emptyList() } catch (e: Exception) { emptyList() }
            render()
        }
    }

    /** Same boxes as the website map: at the spot the Command Center dragged each to, else the outline's middle. */
    private suspend fun loadBoxes(): List<Box> {
        val admins = FirestoreAccountRepository().admins().filter { it.approved && it.barangay != null }
        val moved = try {
            FirebaseFirestore.getInstance().collection("barangay_positions").get().await().documents.mapNotNull { d ->
                val la = d.getDouble("latitude"); val lo = d.getDouble("longitude")
                if (la != null && lo != null) d.id to (la to lo) else null
            }.toMap()
        } catch (e: Exception) { emptyMap() }   // no saved positions: the outline middles
        return CoverageArea.barangays(this).mapNotNull { a ->
            val (lat, lon) = moved[a.name] ?: Areas.centroid(a) ?: return@mapNotNull null
            val people = admins.filter { it.barangay.equals(a.name, ignoreCase = true) }
            val color = when {
                people.isEmpty() -> 0xFF8A90A0.toInt()
                a.name in CoverageArea.TAGUIG_BARANGAYS -> 0xFFD32F2F.toInt()
                else -> 0xFF1565C0.toInt()
            }
            Box(GeoPoint(lat, lon), color, a.name + "\n" + people.joinToString(", ") { it.name }.ifEmpty { "No admin yet" })
        }
    }

    private fun boxIcon(color: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = 4f * resources.displayMetrics.density
        setStroke((2 * resources.displayMetrics.density).toInt(), 0xFFFFFFFF.toInt())
        val s = (16 * resources.displayMetrics.density).toInt(); setSize(s, s)
    }

    private fun drawMap(shown: List<Report>) {
        val map = b.ccbMap
        map.overlays.clear()
        MapConfig.addAttribution(map)
        boxes.forEach { bx ->
            map.overlays.add(Marker(map).apply {
                position = bx.at; title = bx.title; icon = boxIcon(bx.color)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            })
        }
        val points = mutableListOf<GeoPoint>()
        shown.forEach { r ->
            val lat = r.latitude; val lon = r.longitude
            if (!r.hasLocation || lat == null || lon == null) return@forEach
            val at = GeoPoint(lat, lon)
            points += at
            map.overlays.add(Marker(map).apply {
                position = at; title = caseTitle(r)
                // An SOS nobody has verified yet carries the design's halo ring
                icon = ContextCompat.getDrawable(this@CcMonitorActivity, when {
                    !r.isSos -> R.drawable.dot_ccb_amber
                    r.verification.isVerified -> R.drawable.dot_ccb_sos
                    else -> R.drawable.dot_ccb_sos_halo
                })
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> open(r); true }
            })
        }
        map.invalidate()
    }

    private fun caseTitle(r: Report): String =
        r.ccTitle()

    private fun drawList(shown: List<Report>, now: Long) {
        b.caseList.removeAllViews()
        if (shown.isEmpty()) {
            b.caseList.addView(TextView(this).apply {
                text = "No active cases"; textSize = 13f; setTextColor(ContextCompat.getColor(context, R.color.ccb_muted))
                typeface = ResourcesCompat.getFont(context, R.font.arya)
                setPadding(0, 16, 0, 0)
            })
            return
        }
        shown.forEach { r ->
            val row = ItemCcbCaseBinding.inflate(layoutInflater, b.caseList, false)
            row.tvCaseTitle.text = caseTitle(r)
            val (label, bg, fg) = when {
                r.sentTo.isNotEmpty() -> Triple("Sent", R.drawable.bg_ccb_status_blue, R.color.ccb_blue_fg)
                r.verification.isVerified -> Triple("Verified", R.drawable.bg_ccb_status_green, R.color.ccb_green_fg)
                else -> Triple("Unverified", R.drawable.bg_ccb_status_red, R.color.ccb_red_fg)
            }
            row.tvCaseStatus.text = label
            row.tvCaseStatus.setBackgroundResource(bg)
            row.tvCaseStatus.setTextColor(ContextCompat.getColor(this, fg))
            row.tvCaseAddr.text = PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation })
            row.tvCaseAgo.text = "${AgeText.short(now - r.timestamp)} ago"
            row.root.setOnClickListener { open(r) }
            // Who has it: a blue box once it is sent to barangays or assigned to an admin, a grey one while nobody has it
            val canAssign = CcExtras.screenFor(r, FirebaseRepository.currentUser?.uid) == CcMonitorActivity::class.java
            val (text, boxBg, boxFg) = when {
                r.sentTo.isNotEmpty() -> Triple(getString(R.string.case_sent_to, r.sentTo.joinToString(", ")), R.drawable.bg_ccb_status_blue, R.color.ccb_blue_fg)
                r.assignedName != null -> Triple(getString(R.string.case_assigned_to, r.assignedName), R.drawable.bg_ccb_status_blue, R.color.ccb_blue_fg)
                else -> Triple(getString(if (canAssign) R.string.case_unassigned_tap else R.string.case_unassigned), R.drawable.bg_ccb_status_grey, R.color.ccb_grey_fg)
            }
            row.tvCaseAssign.text = text
            row.tvCaseAssign.setBackgroundResource(boxBg)
            row.tvCaseAssign.setTextColor(ContextCompat.getColor(this, boxFg))
            if (canAssign) row.tvCaseAssign.setOnClickListener { startActivity(CcExtras.intent(this, CcRequestActivity::class.java, r)) }
            b.caseList.addView(row.root)
        }
    }
}
