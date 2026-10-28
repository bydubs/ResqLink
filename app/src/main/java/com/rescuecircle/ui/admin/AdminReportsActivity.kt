package com.rescuecircle.ui.admin

import com.rescuecircle.routing.graph.PlaceLabel
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.text.format.DateUtils
import android.view.ViewGroup
import android.view.Window
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.rescuecircle.databinding.DialogReportDetailBinding
import com.rescuecircle.map.MapConfig
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminReportsBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.Agency
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.ResponderOrder
import com.rescuecircle.model.SosSource
import com.rescuecircle.model.SosTrigger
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
    companion object {
        /** Pass "completed" to open on the completed reports. */
        const val EXTRA_FILTER = "filter"
    }
    private lateinit var b: ActivityAdminReportsBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var currentFilter = ReportFilter.ALL
    /** The agency being looked at; null is all of them. */
    private var agency: Agency? = null
    /** On the SOS chip the dropdown picks how the SOS was sent instead; null is all of them. */
    private var trigger: SosTrigger? = null
    /** Everything the current filter fetched; [reports] is what is left after the agency is applied. */
    private var loaded: List<Report> = emptyList()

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
        setupDropdown()
        // The dashboard's Closed tile opens straight onto the completed reports
        if (intent.getStringExtra(EXTRA_FILTER) == "completed") selectFilter(ReportFilter.COMPLETED)
        else loadReports()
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
    private fun filterChips() = mapOf(
        b.filterCompleted to ReportFilter.COMPLETED,
        b.filterActive    to ReportFilter.ACTIVE,
        b.filterSos       to ReportFilter.SOS
    )

    private fun setupFilters() {
        filterChips().forEach { (view, type) -> view.setOnClickListener { selectFilter(type) } }
        styleChips()
    }

    /** Picks a chip; tapping the one already picked lets go of it, which shows every report again. */
    private fun selectFilter(type: ReportFilter) {
        currentFilter = if (type == currentFilter) ReportFilter.ALL else type
        styleChips()
        loadReports()
    }

    /** Highlights the chip of the current filter and puts its name in the title. */
    private fun styleChips() {
        filterChips().forEach { (view, type) ->
            val on = type == currentFilter
            view.setBackgroundResource(if (on) R.drawable.bg_filter_active else R.drawable.bg_archive_chip)
            view.setTextColor(if (on) Color.WHITE else 0xFF90A1B9.toInt())
        }
        b.tvReportsTitle.text = when (currentFilter) {
            ReportFilter.COMPLETED -> "Completed"
            ReportFilter.ACTIVE -> "Active"
            ReportFilter.SOS -> "SOS"
            else -> "Reports"
        }
        if (::adapter.isInitialized && b.agencyMenu.childCount > 0) buildDropdown()
    }

    /** The dropdown beside the title, and what closes it. Its entries come from [buildDropdown]. */
    private fun setupDropdown() {
        buildDropdown()
        b.agencyPill.setOnClickListener {
            b.agencyMenu.visibility = if (b.agencyMenu.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        // Touching the list closes the dropdown, and Back closes it before leaving the screen.
        b.rvReports.setOnTouchListener { _, _ -> b.agencyMenu.visibility = View.GONE; false }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (b.agencyMenu.visibility == View.VISIBLE) b.agencyMenu.visibility = View.GONE
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
    }

    /**
     * The dropdown's entries: the agencies, or on the SOS chip how the SOS was sent
     * (pressed, shake, SMS fallback). Each is a title with a line saying what it covers.
     */
    private fun buildDropdown() {
        val sos = currentFilter == ReportFilter.SOS
        fun item(title: String, blurb: String?, pick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (resources.displayMetrics.density * 14).toInt(); val padV = (resources.displayMetrics.density * 8).toInt()
            setPadding(pad, padV, pad, padV)
            addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(Color.WHITE) })
            if (blurb != null) addView(TextView(context).apply { text = blurb; textSize = 12f; setTextColor(0xFF7C8696.toInt()) })
            setOnClickListener { pick(); b.agencyMenu.visibility = View.GONE; updatePill()
            // While a load runs, [loaded] is the previous filter's; the load ends in showReports() anyway
            if (b.reportsLoading.visibility != View.VISIBLE) showReports()
        }
        }
        b.agencyMenu.removeAllViews()
        if (sos) {
            b.agencyMenu.addView(item("All SOS", null) { trigger = null })
            SosTrigger.entries.forEach { t -> b.agencyMenu.addView(item(t.label, t.blurb) { trigger = t }) }
        } else {
            b.agencyMenu.addView(item("All agencies", null) { agency = null })
            Agency.entries.forEach { a -> b.agencyMenu.addView(item(a.department, a.blurb) { agency = a }) }
        }
        updatePill()
    }

    /** The pill says what is picked: "All" until an agency (or, on SOS, a type) is chosen. */
    private fun updatePill() {
        b.tvAgencyPill.text =
            if (currentFilter == ReportFilter.SOS) trigger?.label ?: "All SOS"
            else agency?.department ?: "All"
    }

    /** Shows [loaded] narrowed to the chosen agency, ordered for the responder. */
    private fun showReports() {
        val sos = currentFilter == ReportFilter.SOS
        val shown = loaded.filter { r -> if (sos) trigger?.matches(r) ?: true else agency?.handles(r) ?: true }
        reports.clear(); reports.addAll(ranked(shown))
        if (reports.isEmpty()) {
            b.rvReports.visibility = View.GONE
            b.tvNoReports.text = when {
                sos && trigger != null -> "No ${trigger!!.label} requests"
                !sos && agency != null -> "No ${agency!!.department} reports"
                else -> "No reports yet"
            }
            b.tvNoReports.visibility = View.VISIBLE
        } else {
            b.tvNoReports.visibility = View.GONE
            b.rvReports.visibility = View.VISIBLE
            adapter.notifyDataSetChanged()
        }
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
                AdminScope.refresh(this@AdminReportsActivity)
                loaded = AdminScope.filter(this@AdminReportsActivity, repository.getReports(currentFilter)).filterNot { it.isExpired(now) }
                b.reportsLoading.visibility = View.GONE
                showReports()
            } catch (e: Exception) {
                b.reportsLoading.visibility = View.GONE
                b.tvNoReports.text = "Failed to load reports"; b.tvNoReports.visibility = View.VISIBLE
            }
        }
    }

    // ── Details card ──────────────────────────────────────────────────────────
    /** The report's details in a floating, see-through card over the list; Track and the actions hand off from it. */
    private fun showReportDetail(r: Report) {
        val v = DialogReportDetailBinding.inflate(layoutInflater)
        val dateStr = SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.getDefault()).format(Date(r.timestamp))
        val ago = DateUtils.getRelativeTimeSpanString(r.timestamp, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
        val card = ReportCardFormat.detailCard(r, dateStr, ago)
        v.tvHeading.text = card.heading; v.tvTitle.text = card.title
        v.tvVictim.text = card.victim; v.tvAgency.text = card.agency
        v.tvReported.text = card.reported; v.tvElapsed.text = card.elapsed
        v.tvStatus.text = card.status; v.tvVerified.text = card.verified
        v.tvPlace.text = card.place; v.tvGps.text = card.gps
        v.tvDescription.text = card.description
        val barangays = CoverageArea.barangays(this)
        v.tvBarangay.text = ReportCardFormat.barangayLine(r, barangays).trim()
        v.tvBarangay.visibility = if (v.tvBarangay.text.isEmpty()) View.GONE else View.VISIBLE

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(v.root)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window?.setDimAmount(0.45f)
        }
        val track = { dialog.dismiss(); startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", r.id)) }
        v.btnClose.setOnClickListener { dialog.dismiss() }
        v.btnTrack.setOnClickListener { track() }
        v.btnExpand.setOnClickListener { track() }
        v.btnActions.setOnClickListener { dialog.dismiss(); showActions(r) }

        val lat = r.latitude; val lon = r.longitude
        if (!r.hasLocation || lat == null || lon == null) {
            v.mapBox.visibility = View.GONE
        } else {
            val at = GeoPoint(lat, lon)
            v.detailMap.apply {
                setTileSource(MapConfig.tileSource)
                MapConfig.addAttribution(this)
                controller.setZoom(17.0); controller.setCenter(at)
                overlays.add(Marker(this).apply {
                    position = at; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = ContextCompat.getDrawable(context, R.drawable.ic_location)?.mutate()?.also { DrawableCompat.setTint(it, 0xFFC21111.toInt()) }
                })
                setOnTouchListener { _, _ -> true }   // a preview: the expand button opens the live map
                onResume()
            }
            dialog.setOnDismissListener { v.detailMap.onDetach() }
        }
        dialog.show()

        // The nearest station arrives after the card is up; it is left out when offline or on error.
        if (!r.hasLocation) return
        lifecycleScope.launch {
            val centers = centers ?: try {
                withTimeoutOrNull(4000) { commandCenters.all() }?.also { centers = it }
            } catch (e: Exception) { null } ?: return@launch
            val nearest = CommandCenters.nearest(centers, r, barangays) ?: return@launch
            if (dialog.isShowing) { v.tvNearest.text = "Nearest station: ${nearest.label}"; v.tvNearest.visibility = View.VISIBLE }
        }
    }

    /** Call the reporter, record what the call found, fix the barangay, or close the report. Verifying never changes its status. */
    private fun showActions(r: Report) {
        val outcomes = Verification.outcomes
        val labels = (listOf("Open the verify screen", "Call reporter") + outcomes.map { it.displayName } + "Set barangay" + "Mark complete").toTypedArray()
        AlertDialog.Builder(this).setTitle("Verify by call")
            .setItems(labels) { _, which ->
                when {
                    which == 0 -> startActivity(CcExtras.intent(this, CcVerifyActivity::class.java, r))
                    which == 1 -> callReporter(r)
                    which <= outcomes.size + 1 -> askNoteThenVerify(r, outcomes[which - 2])
                    which == outcomes.size + 2 -> pickBarangay(r)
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
}
