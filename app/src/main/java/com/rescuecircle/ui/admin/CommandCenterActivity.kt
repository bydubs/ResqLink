package com.rescuecircle.ui.admin

import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCommandCenterBinding
import com.rescuecircle.databinding.ItemCcaRequestBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.Agency
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.Report
import com.rescuecircle.model.latestOpenPerSender
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/** A request nobody has acted on for [Report.EXPIRY_MS] stays listed here, tagged, since only the Command Center can route it. */
internal fun Report.ccAge(now: Long): String = ccAgo(now - timestamp) + if (isExpired(now)) " · overdue" else ""

/** "2 min ago" the way the Command Center design writes it. */
internal fun ccAgo(ageMs: Long): String = when {
    ageMs < 60_000 -> "just now"
    ageMs < 3_600_000 -> "${ageMs / 60_000} min ago"
    ageMs < 86_400_000 -> "${ageMs / 3_600_000} hr ago"
    else -> "${ageMs / 86_400_000} d ago"
}

/**
 * The Command Center's dashboard: how many are urgent, active and closed, and the requests nobody has been
 * handed yet (SOS or incident). Tapping one opens the screen for what is next for it ([CcExtras.screenFor]).
 * It sees everything; the barangay admins only see their own (see [AdminScope]).
 */
class CommandCenterActivity : AppCompatActivity() {
    private lateinit var b: ActivityCommandCenterBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private val accounts by lazy { FirestoreAccountRepository() }
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var activeSosSubscription: Subscription? = null
    private var adminsSubscription: Subscription? = null
    /** Admins waiting for approval, and the ids already announced so only a new sign-up raises the top message. */
    private var pendingAdmins: List<AdminSummary> = emptyList()
    private var announcedAdmins: Set<String>? = null
    private var loadJob: Job? = null

    private var showSos = true
    private var allSos: List<Report> = emptyList()
    private var allReports: List<Report> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The role is read from Firestore at sign-in; a barangay admin has no business here
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        b = ActivityCommandCenterBinding.inflate(layoutInflater)
        setContentView(b.root)

        CcNav.bind(this, b.ccNav, CcNav.Tab.MONITOR, 0xFF1D2026.toInt())
        b.btnMenu.setOnClickListener { b.ccDrawer.openDrawer(GravityCompat.END) }
        b.itemStats.setOnClickListener { closePanelThen { startActivity(Intent(this, AdminStatisticsActivity::class.java)) } }
        b.itemAdmins.setOnClickListener { closePanelThen { showAdmins() } }
        b.itemSettings.setOnClickListener { closePanelThen { startActivity(Intent(this, AdminSettingsActivity::class.java)) } }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (b.ccDrawer.isDrawerOpen(GravityCompat.END)) b.ccDrawer.closeDrawer(GravityCompat.END)
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        b.btnBell.setOnClickListener { showBell() }
        b.tvViewAll.setOnClickListener { startActivity(Intent(this, CcReportsActivity::class.java)) }
        b.tabSos.setOnClickListener { pickKind(sos = true) }
        b.tabIncident.setOnClickListener { pickKind(sos = false) }
    }

    override fun onResume() {
        super.onResume()
        // Both listeners fire once on subscribe, which loads the first time
        activeSosSubscription = repository.observeActiveSos(
            onError = { e -> Log.e("CommandCenter", "Active SOS listener error: ${e.message}") }
        ) { load() }
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("CommandCenter", "Reports listener error: ${e.message}") }
        ) { load() }
        adminsSubscription = accounts.observePendingAdmins(
            onError = { e -> Log.e("CommandCenter", "Admins listener error: ${e.message}") }
        ) { list ->
            val known = announcedAdmins
            val fresh = if (known == null) emptyList() else list.filter { it.id !in known }
            announcedAdmins = list.map { it.id }.toSet()
            pendingAdmins = list
            if (fresh.isNotEmpty()) showTopMessage("New admin waiting for approval: ${fresh.joinToString { it.name }}", long = true)
            render()
        }
    }

    override fun onPause() {
        super.onPause()
        sosSubscription?.cancel()
        reportsSubscription?.cancel()
        activeSosSubscription?.cancel()
        adminsSubscription?.cancel()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            delay(RELOAD_DEBOUNCE_MS)   // the listeners fire together on subscribe; only the last one loads
            try {
                allSos = repository.getAllSos()
                allReports = repository.getAllReports()
                render()
            } catch (e: Exception) {
                Log.e("CommandCenter", "Error loading: ${e.message}")
                b.tvUnassigned.text = "Couldn't load requests"
            }
        }
    }

    private fun pickKind(sos: Boolean) {
        showSos = sos
        b.tabSos.setBackgroundResource(if (sos) R.drawable.bg_cca_segment_on else 0)
        b.tabSos.setTextColor(if (sos) 0xFFF2F3F5.toInt() else ContextCompat.getColor(this, R.color.cca_text_dark))
        b.tabIncident.setBackgroundResource(if (sos) 0 else R.drawable.bg_cca_segment_on)
        b.tabIncident.setTextColor(if (sos) ContextCompat.getColor(this, R.color.cca_text_dark) else 0xFFF2F3F5.toInt())
        render()
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val sos = allSos
        val reports = allReports

        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        // The three tiles count today's requests, as their "Today" caption says
        val today = (sos.latestOpenPerSender() + reports.latestOpenPerSender()).filter { it.timestamp >= startOfToday }
        b.tvUrgent.text = "%02d".format(today.count { it.statusOrPending == ReportStatus.PENDING || it.statusOrPending == ReportStatus.IMMEDIATE })
        b.tvActive.text = "%02d".format(today.count { it.statusOrPending != ReportStatus.COMPLETED })
        b.tvAssigned.text = "%02d".format(today.count { it.statusOrPending != ReportStatus.COMPLETED && it.isRouted })   // handed to an admin or sent to barangays
        b.tvClosed.text = "%02d".format(today.count { it.statusOrPending == ReportStatus.COMPLETED })

        // One row per sender, as the tiles count them; unassigned ones first, then those already handed on (so a tile's 1 is always a row)
        val openOf = { l: List<Report> -> l.latestOpenPerSender().filter { it.statusOrPending != ReportStatus.COMPLETED } }
        val open = openOf(if (showSos) sos else reports).sortedWith(compareBy<Report> { it.isRouted }.thenByDescending { it.timestamp })
        val waiting = open.count { !it.isRouted }
        b.tvUnassigned.text = when {
            waiting == open.size -> if (open.size == 1) "1 unassigned request" else "${open.size} unassigned requests"
            else -> "${open.size} open requests · $waiting unassigned"
        }
        // The bell dot is for requests nobody has been given yet, of either kind, so it doesn't change with the tab
        b.bellDot.visibility = if ((openOf(sos) + openOf(reports)).any { !it.isRouted }) View.VISIBLE else View.GONE

        b.requestList.removeAllViews()
        val me = FirebaseRepository.currentUser?.uid
        open.forEach { r ->
            val row = ItemCcaRequestBinding.inflate(layoutInflater, b.requestList, false)
            row.tvAgency.text = if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department)
            row.tvTitle.text = if (r.isSos) (r.description?.takeIf { it.isNotBlank() } ?: "SOS request") else r.typeLabel
            row.tvAddress.text = PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation })
            row.tvAgo.text = r.ccAge(now) + if (r.isRouted) (if (r.sentTo.isNotEmpty()) " · Sent" else " · Assigned") else ""
            row.root.setOnClickListener { startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r)) }
            b.requestList.addView(row.root)
        }
    }

    /** The bell: every request nobody has been given yet, newest first; tapping one opens it. */
    private fun showBell() {
        val now = System.currentTimeMillis()
        val me = FirebaseRepository.currentUser?.uid
        val open = (allSos + allReports).latestOpenPerSender().filter { it.statusOrPending != ReportStatus.COMPLETED && !it.isRouted }.sortedByDescending { it.timestamp }
        val admins = pendingAdmins.map { a -> Notice("ADMIN", a.name, "Wants to join as an admin · ${a.email}", "", false) { adminActions(a) } }
        NotificationSheet.show(this, "Notifications", admins + open.map { r ->
            Notice(if (r.isSos) "SOS" else Agency.codeOf(r.label ?: r.department),
                if (r.isSos) (r.description?.takeIf { it.isNotBlank() } ?: "SOS request") else r.typeLabel,
                PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation }), r.ccAge(now), r.isSos || r.isExpired(now)) {
                startActivity(CcExtras.intent(this, CcExtras.screenFor(r, me), r))
            }
        })
    }

    private fun closePanelThen(action: () -> Unit) {
        b.ccDrawer.closeDrawer(GravityCompat.END)
        action()
    }

    // ── Admins: approve, assign a barangay ────────────────────────────────────

    /** Every admin, those waiting for approval first; tapping one offers what can be done to it. */
    private fun showAdmins() {
        lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) {
                Toast.makeText(this@CommandCenterActivity, ErrorText.of(e), Toast.LENGTH_LONG).show(); return@launch
            }
            NotificationSheet.show(this@CommandCenterActivity, "Admins",
                admins.map { a -> Notice(if (a.approved) "ADMIN" else "NEW", a.name, a.status, "", !a.approved) { adminActions(a) } },
                subtitle = admins.count { !it.approved }.let { if (it == 0) "All approved" else "$it waiting for approval" }, emptyText = "No admins yet")
        }
    }

    private fun adminActions(a: AdminSummary) {
        val label = if (!a.approved) "Approve" else "Assign barangay"
        NotificationSheet.show(this, a.name, listOf(Notice("", label, a.email, "", false) { if (!a.approved) approve(a) else pickBarangayFor(a) }), subtitle = a.status)
    }

    private fun approve(a: AdminSummary) {
        lifecycleScope.launch {
            try {
                accounts.approveAdmin(a.id)
                Toast.makeText(this@CommandCenterActivity, "Approved ${a.name}", Toast.LENGTH_SHORT).show()
                showAdmins()
            } catch (e: Exception) {
                Toast.makeText(this@CommandCenterActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** One of the 10 barangays, or none (that admin then sees every report). */
    private fun pickBarangayFor(a: AdminSummary) {
        val areas = CoverageArea.barangays(this).sortedBy { it.name }
        if (areas.isEmpty()) { Toast.makeText(this, "Barangay map missing", Toast.LENGTH_LONG).show(); return }
        val names = listOf("No barangay (sees every report)") + areas.map { it.name }
        var picked = areas.indexOfFirst { it.name == a.barangay } + 1   // 0 = none
        NotificationSheet.show(this, "Barangay for ${a.name}", names.mapIndexed { i, n ->
            Notice("", n, if (i == picked) "Current" else "", "", false) { assign(a, areas.getOrNull(i - 1)) }
        }, subtitle = "Pick the barangay this admin answers for")
    }

    /** Sets the barangay on the admin's account and keeps its station (used for "nearest station") in step. */
    private fun assign(a: AdminSummary, area: AreaBorder?) {
        lifecycleScope.launch {
            try {
                accounts.assignBarangay(a.id, area?.name)
                val centers = FirestoreCommandCenterRepository()
                if (area == null) centers.remove(a.id)
                else Areas.centroid(area)?.let { (lat, lon) ->
                    centers.save(CommandCenter(a.id, CommandCenters.barangayCenterName(area.name), "", lat, lon, a.name))
                }
                Toast.makeText(this@CommandCenterActivity, "Saved for ${a.name}", Toast.LENGTH_SHORT).show()
                showAdmins()
            } catch (e: Exception) {
                Toast.makeText(this@CommandCenterActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
            }
        }
    }
}
