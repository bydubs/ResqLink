package com.rescuecircle.ui.admin

import com.rescuecircle.routing.graph.PlaceLabel
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminReportsBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.ResponderOrder
import com.rescuecircle.model.SosSource
import com.rescuecircle.model.Verification
import com.rescuecircle.repository.CommandCenterRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.RelayGuard
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.utils.SosCode
import com.rescuecircle.ui.admin.dashboard.ResponderLocation
import com.rescuecircle.ui.admin.reports.ReportCardAdapter
import com.rescuecircle.ui.admin.reports.ReportCardFormat
import com.rescuecircle.ui.admin.reports.ReportSelection
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminReportsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminReportsBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var currentFilter = ReportFilter.ALL

    private val reports       = mutableListOf<Report>()
    private val selection    = ReportSelection()
    private lateinit var adapter: ReportCardAdapter
    private val commandCenters: CommandCenterRepository by lazy { FirestoreCommandCenterRepository() }
    private var centers: List<CommandCenter>? = null
    private var loadJob: Job? = null
    private var reportsSubscription: Subscription? = null
    // The responder's position, to list open reports nearest first; stays null without permission
    private val responder by lazy { ResponderLocation(this) }

    // Drops requests that pass their 95 minutes while the screen is open, as the dashboard does
    private val expiryHandler = Handler(Looper.getMainLooper())
    private val expiryTick = object : Runnable {
        override fun run() {
            dropExpired()
            expiryHandler.postDelayed(this, Report.EXPIRY_CHECK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        b = ActivityAdminReportsBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ReportCardAdapter(reports, selection,
            adminDepartment = { getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "") ?: "" },
            onClick     = { report -> onCardClick(report) },
            onLongClick = { report -> enterSelectionMode(report) }
        )
        b.rvReports.layoutManager = LinearLayoutManager(this)
        b.rvReports.adapter = adapter

        b.btnStatistics.setOnClickListener { startActivity(Intent(this, AdminStatisticsActivity::class.java)) }
        b.btnPasteSos.setOnClickListener { pasteSosCode() }
        b.btnCancelSelection.setOnClickListener { exitSelectionMode() }
        b.btnDeleteSelected.setOnClickListener  { confirmDeleteSelected() }

        setupFilters()
        loadReports()
        setupBottomNav()
    }

    override fun onStart() {
        super.onStart()
        // Reload when a report is filed or completed while this screen is open
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> android.util.Log.e("AdminReports", "Reports listener error: ${e.message}") }
        ) { if (!selection.active) loadReports() }
    }

    override fun onStop() {
        super.onStop()
        reportsSubscription?.cancel()
        reportsSubscription = null
    }

    override fun onResume() {
        super.onResume()
        loadReports()
        responder.start { reRank() }
        expiryHandler.postDelayed(expiryTick, Report.EXPIRY_CHECK_MS)
    }

    override fun onPause() {
        super.onPause()
        responder.stop()
        expiryHandler.removeCallbacks(expiryTick)
    }

    /**
     * [list] with open reports nearest the responder first and finished ones below, once the
     * position is known. The Completed filter is history, so it keeps its newest-first order.
     */
    private fun ranked(list: List<Report>): List<Report> {
        val lat = responder.lat ?: return list
        val lon = responder.lon ?: return list
        if (currentFilter == ReportFilter.COMPLETED) return list
        return ResponderOrder.nearestFirst(list, lat, lon) { it }
    }

    /** Re-orders the list when the responder's position arrives or changes a good way. */
    private fun reRank() {
        if (selection.active || reports.size < 2) return   // don't shift rows under a selection in progress
        val ranked = ranked(reports.toList())
        if (ranked.map { it.id } == reports.map { it.id }) return
        reports.clear(); reports.addAll(ranked)
        adapter.notifyDataSetChanged()
    }

    /** Removes unattended reports that have just passed [Report.EXPIRY_MS]; finished ones never expire. */
    private fun dropExpired() {
        if (selection.active) return   // don't shift rows under a selection in progress
        val now = System.currentTimeMillis()
        if (!reports.removeAll { it.isExpired(now) }) return
        adapter.notifyDataSetChanged()
        if (reports.isEmpty()) { b.rvReports.visibility = View.GONE; b.tvNoReports.visibility = View.VISIBLE }
    }

    // ── Selection mode ────────────────────────────────────────────────────────
    private fun enterSelectionMode(report: Report) {
        selection.enter(report.id)
        updateSelectionUI()
        adapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        selection.exit()
        b.selectionToolbar.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionUI() {
        b.selectionToolbar.visibility = View.VISIBLE
        b.tvSelectionCount.text = "${selection.count} selected"
    }

    private fun onCardClick(report: Report) {
        if (selection.active) {
            selection.toggle(report.id)
            if (!selection.active) exitSelectionMode() else updateSelectionUI()
            adapter.notifyDataSetChanged()
        } else {
            showReportDetail(report)
        }
    }

    private fun confirmDeleteSelected() {
        val count = selection.count
        if (count == 0) return
        AlertDialog.Builder(this)
            .setTitle("Delete $count report${if (count > 1) "s" else ""}?")
            .setMessage("This will permanently delete the selected report${if (count > 1) "s" else ""}. This cannot be undone.")
            .setPositiveButton("Delete") { _, _ -> deleteSelected() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteSelected() {
        lifecycleScope.launch {
            var deleted = 0
            val toDelete = selection.selected()
            for (report in reports.filter { it.id in toDelete }) {
                try {
                    repository.delete(report)
                    deleted++
                } catch (e: Exception) {
                    android.util.Log.e("AdminReports", "Delete failed: ${e.message}")
                }
            }
            Toast.makeText(this@AdminReportsActivity, "Deleted $deleted report${if (deleted > 1) "s" else ""}", Toast.LENGTH_SHORT).show()
            exitSelectionMode()
            loadReports()
        }
    }

    // ── Filters ───────────────────────────────────────────────────────────────
    private fun setupFilters() {
        val filters = mapOf(
            b.filterAll       to ReportFilter.ALL,
            b.filterCompleted to ReportFilter.COMPLETED,
            b.filterActive    to ReportFilter.ACTIVE,
            b.filterFire      to ReportFilter.FIRE,
            b.filterCrime     to ReportFilter.CRIME,
            b.filterSos       to ReportFilter.SOS
        )
        val allViews = filters.keys.toList()
        filters.forEach { (view, type) ->
            view.setOnClickListener {
                allViews.forEach { it.setBackgroundResource(R.drawable.bg_filter_inactive); (it as TextView).setTextColor(0xFF888888.toInt()) }
                view.setBackgroundResource(R.drawable.bg_filter_active); (view as TextView).setTextColor(0xFFFFFFFF.toInt())
                currentFilter = type; loadReports()
            }
        }
        b.filterAll.setBackgroundResource(R.drawable.bg_filter_active)
        b.filterAll.setTextColor(0xFFFFFFFF.toInt())
    }

    // ── Load from Firestore ───────────────────────────────────────────────────
    private fun loadReports() {
        loadJob?.cancel()   // cancel any in-flight load to prevent duplicate results
        b.reportsLoading.visibility = View.VISIBLE
        b.tvNoReports.visibility = View.GONE
        b.rvReports.visibility = View.GONE

        loadJob = lifecycleScope.launch {
            try {
                val now = System.currentTimeMillis()
                val loaded = repository.getReports(currentFilter).filterNot { it.isExpired(now) }
                reports.clear(); reports.addAll(ranked(loaded))

                b.reportsLoading.visibility = View.GONE
                if (reports.isEmpty()) { b.tvNoReports.visibility = View.VISIBLE }
                else { b.rvReports.visibility = View.VISIBLE; adapter.notifyDataSetChanged() }

            } catch (e: Exception) {
                b.reportsLoading.visibility = View.GONE
                b.tvNoReports.text = "Failed to load reports"; b.tvNoReports.visibility = View.VISIBLE
            }
        }
    }

    // ── Detail dialog ─────────────────────────────────────────────────────────
    private fun showReportDetail(r: Report) {
        val dateStr = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(r.timestamp))
        val barangays = CoverageArea.barangays(this)
        val (title, message) = ReportCardFormat.detail(r, dateStr, barangays = barangays)
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Track") { _, _ -> startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", r.id)) }
            .setNeutralButton("Verify / Actions") { _, _ -> showActions(r) }
            .setNegativeButton("Close", null).show()
        // The nearest station arrives after the dialog is up; it is left out when offline or on error.
        if (!r.hasLocation) return
        lifecycleScope.launch {
            val centers = centers ?: try {
                withTimeoutOrNull(4000) { commandCenters.all() }?.also { centers = it }
            } catch (e: Exception) { null } ?: return@launch
            val nearest = CommandCenters.nearest(centers, r, barangays) ?: return@launch
            if (dialog.isShowing) dialog.setMessage(ReportCardFormat.detail(r, dateStr, nearest, barangays).message)
        }
    }

    /** Call the reporter, record what the call found, fix the barangay, or close the report. Verifying never changes its status. */
    private fun showActions(r: Report) {
        val outcomes = Verification.outcomes
        val labels = (listOf("Call reporter") + outcomes.map { it.displayName } + "Set barangay" + "Mark complete").toTypedArray()
        AlertDialog.Builder(this).setTitle("Verify by call")
            .setItems(labels) { _, which ->
                when {
                    which == 0 -> callReporter(r)
                    which <= outcomes.size -> askNoteThenVerify(r, outcomes[which - 1])
                    which == outcomes.size + 1 -> pickBarangay(r)
                    else -> markComplete(r)
                }
            }
            .setNegativeButton("Back") { _, _ -> showReportDetail(r) }
            .show()
    }

    /**
     * GPS can drift across a border, so after asking the reporter where they are the admin can pin the
     * barangay. The first entry hands the decision back to the GPS position.
     */
    private fun pickBarangay(r: Report) {
        val areas = CoverageArea.barangays(this)
        if (areas.isEmpty()) { Toast.makeText(this, "Barangay map missing", Toast.LENGTH_LONG).show(); return }
        val names = areas.map { it.name }.sorted()
        val gps = Areas.barangayOf(areas, r.copy(barangay = null)) ?: "no location"
        val items = (listOf("Use GPS location ($gps)" + if (r.barangay == null) "  ✓" else "") +
            names.map { if (it == r.barangay) "$it  ✓" else it }).toTypedArray()
        AlertDialog.Builder(this).setTitle("Barangay")
            .setItems(items) { _, which -> saveBarangay(r, names.getOrNull(which - 1)) }
            .setNegativeButton("Back") { _, _ -> showActions(r) }
            .show()
    }

    private fun saveBarangay(r: Report, barangay: String?) {
        lifecycleScope.launch {
            try {
                repository.setBarangay(r, barangay)
                Toast.makeText(this@AdminReportsActivity, barangay?.let { "Barangay: $it" } ?: "Using GPS location", Toast.LENGTH_SHORT).show()
                loadReports()
            } catch (e: Exception) {
                Toast.makeText(this@AdminReportsActivity, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Takes a pasted SOS text or code (see [SosCode]), shows what it says, and saves it as an SOS on confirmation. */
    private fun pasteSosCode() {
        val input = EditText(this).apply {
            hint = "Paste the SOS text or its Ref code"
            minLines = 3; gravity = android.view.Gravity.TOP
        }
        AlertDialog.Builder(this).setTitle("Paste SOS code").setView(input)
            .setPositiveButton("Read") { _, _ ->
                val code = SosCode.decode(input.text.toString())
                if (code == null) {
                    Toast.makeText(this, "No valid SOS code found. Copy the whole text, including the Ref code.", Toast.LENGTH_LONG).show()
                } else confirmSosCode(code)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirmSosCode(code: SosCode.Decoded) {
        val ageMin = ((System.currentTimeMillis() - code.atMs) / 60_000L).coerceAtLeast(0)
        val stale = if (ageMin * 60_000L > Report.EXPIRY_MS) "\n\nOlder than 95 minutes: the dashboard will not list it as active." else ""
        val place = PlaceLabel.ofBundled(code.latitude, code.longitude) ?: SmsHelper.formatCoords(code.latitude, code.longitude)
        AlertDialog.Builder(this).setTitle("Save this SOS?")
            .setMessage("${code.name.ifBlank { "Unknown" }}\n$place\n$ageMin min ago$stale")
            .setPositiveButton("Save") { _, _ -> saveSosCode(code) }
            .setNegativeButton("Cancel", null).show()
    }

    /**
     * Saves the SOS the way a relayed text does (admin-only by the rules, repeats and floods dropped by
     * [RelayGuard]). A code carries no phone number, so it is filed under its own id and has no call-back number.
     */
    private fun saveSosCode(code: SosCode.Decoded) {
        val relayer = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val minute = code.atMs / 60_000L
        val id = "code-${code.name.uppercase()}-$minute"
        lifecycleScope.launch {
            val msg = try {
                when {
                    !FirebaseRepository.isAdmin() -> "Only approved admins can save an SOS code"
                    repository.relayedSosExists(id, code.atMs) -> "This SOS is already saved"
                    !RelayGuard.shared.tryRelay(id, RelayGuard.fingerprint(code.latitude, code.longitude), System.currentTimeMillis()) ->
                        "Too many SOS saved just now. Try again in a few minutes."
                    else -> {
                        repository.saveRelayedSos(RelayedSos(
                            userId = id, userName = code.name.ifBlank { "Unknown" }.take(100),
                            latitude = code.latitude, longitude = code.longitude,
                            reason = "SOS code (pasted by admin)", timestamp = code.atMs,
                            source = SosSource.SMS, relayedBy = relayer
                        ))
                        "SOS saved"
                    }
                }
            } catch (e: Exception) { "Failed: ${e.message}" }
            Toast.makeText(this@AdminReportsActivity, msg, Toast.LENGTH_LONG).show()
        }
    }

    /** Opens the dialer on the reporter's number; the admin dials, then records the outcome. */
    private fun callReporter(r: Report) {
        lifecycleScope.launch {
            val number = reporterNumber(r)
            if (number == null) {
                Toast.makeText(this@AdminReportsActivity, "No phone number on file for this reporter", Toast.LENGTH_LONG).show()
                return@launch
            }
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
        }
    }

    /** A report's victim contact, else the reporter's profile phone, else a relayed SOS's own phone-number id. */
    private suspend fun reporterNumber(r: Report): String? {
        r.victimContact?.takeIf { it.isNotBlank() }?.let { return it }
        val uid = r.userId ?: return null
        return try { repository.getUserPhone(uid) } catch (e: Exception) { null }
            ?: uid.takeIf { id -> id.count { it.isDigit() } >= 7 && id.all { it.isDigit() || it in "+- ()" } }
    }

    private fun askNoteThenVerify(r: Report, outcome: Verification) {
        val input = EditText(this).apply { hint = "Note (optional)"; setSingleLine(false) }
        AlertDialog.Builder(this).setTitle(outcome.displayName).setView(input)
            .setPositiveButton("Save") { _, _ -> saveVerification(r, outcome, input.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun saveVerification(r: Report, outcome: Verification, note: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        lifecycleScope.launch {
            try {
                repository.setVerification(r, outcome, note, uid)
                Toast.makeText(this@AdminReportsActivity, "Marked: ${outcome.displayName}", Toast.LENGTH_SHORT).show()
                loadReports()
            } catch (e: Exception) {
                Toast.makeText(this@AdminReportsActivity, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun markComplete(r: Report) {
        lifecycleScope.launch {
            try {
                repository.markCompleted(r)
                Toast.makeText(this@AdminReportsActivity, "Marked as completed", Toast.LENGTH_SHORT).show()
                loadReports()
            } catch (e: Exception) {
                Toast.makeText(this@AdminReportsActivity, "Failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ── Bottom nav ────────────────────────────────────────────────────────────
    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_reports
        b.adminBottomNav.setOnItemSelectedListener { AdminTabNavigator.switchTo(this, AdminTab.REPORTS, it.itemId) }
    }
}
