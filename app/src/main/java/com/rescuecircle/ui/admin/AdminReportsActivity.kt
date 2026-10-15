package com.rescuecircle.ui.admin

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminReportsBinding
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.ResponderOrder
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.ui.admin.dashboard.ResponderLocation
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminReportsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminReportsBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var currentFilter = ReportFilter.ALL

    private val reports       = mutableListOf<Report>()
    private val selectedItems = mutableSetOf<String>()
    private var selectionMode = false
    private lateinit var adapter: ReportAdapter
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
        b = ActivityAdminReportsBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ReportAdapter(reports,
            onClick     = { report -> onCardClick(report) },
            onLongClick = { report -> enterSelectionMode(report) }
        )
        b.rvReports.layoutManager = LinearLayoutManager(this)
        b.rvReports.adapter = adapter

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
        ) { if (!selectionMode) loadReports() }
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
        if (selectionMode || reports.size < 2) return   // don't shift rows under a selection in progress
        val ranked = ranked(reports.toList())
        if (ranked.map { it.id } == reports.map { it.id }) return
        reports.clear(); reports.addAll(ranked)
        adapter.notifyDataSetChanged()
    }

    /** Removes unattended reports that have just passed [Report.EXPIRY_MS]; finished ones never expire. */
    private fun dropExpired() {
        if (selectionMode) return   // don't shift rows under a selection in progress
        val now = System.currentTimeMillis()
        if (!reports.removeAll { it.isExpired(now) }) return
        adapter.notifyDataSetChanged()
        if (reports.isEmpty()) { b.rvReports.visibility = View.GONE; b.tvNoReports.visibility = View.VISIBLE }
    }

    // ── Selection mode ────────────────────────────────────────────────────────
    private fun enterSelectionMode(report: Report) {
        selectionMode = true
        selectedItems.clear()
        selectedItems.add(report.id)
        updateSelectionUI()
        adapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedItems.clear()
        b.selectionToolbar.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionUI() {
        b.selectionToolbar.visibility = View.VISIBLE
        b.tvSelectionCount.text = "${selectedItems.size} selected"
    }

    private fun onCardClick(report: Report) {
        if (selectionMode) {
            if (selectedItems.contains(report.id)) selectedItems.remove(report.id)
            else selectedItems.add(report.id)
            if (selectedItems.isEmpty()) exitSelectionMode()
            else updateSelectionUI()
            adapter.notifyDataSetChanged()
        } else {
            showReportDetail(report)
        }
    }

    private fun confirmDeleteSelected() {
        val count = selectedItems.size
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
            val toDelete = selectedItems.toSet()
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
        val isSos = r.isSos
        val dateStr = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(r.timestamp))
        val locLine = if (r.hasLocation) "Loc: ${"%.5f".format(r.latitude)}, ${"%.5f".format(r.longitude)}" else "Location unavailable"
                val title: String; val message: String
        if (isSos) {
            title   = "SOS — ${r.userName ?: "Unknown"}"
            message = "$locLine\nTime: $dateStr\nStatus: ${r.statusOrPending.raw}\n\n${r.description ?: "SOS Emergency"}"
        } else {
            val userName  = r.userName?.takeIf { it.isNotBlank() } ?: "User #${(r.userId ?: r.id).takeLast(6)}"
            // ACKNOWLEDGED is SOS-only; a report that somehow has it reads as Pending, as before.
            val statusLabel = r.statusOrPending.takeIf { it != ReportStatus.ACKNOWLEDGED }?.displayName ?: ReportStatus.PENDING.displayName
            title   = "$userName — ${r.typeLabel}"
            message = "$locLine\nType: ${r.typeLabel}\nResponders: ${r.respondersLabel()}\nStatus: $statusLabel\nTime: $dateStr\nVictim: ${r.victimName?:"—"}\nContact: ${r.victimContact?:"—"}\n\n${r.description?:"Emergency report filed."}"
        }
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Track") { _, _ -> startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", r.id)) }
            .setNeutralButton("Mark Complete") { _, _ ->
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
            .setNegativeButton("Close", null).show()
    }

    // ── Bottom nav ────────────────────────────────────────────────────────────
    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_reports
        b.adminBottomNav.setOnItemSelectedListener { AdminTabNavigator.switchTo(this, AdminTab.REPORTS, it.itemId) }
    }

    // ── RecyclerView Adapter ──────────────────────────────────────────────────
    inner class ReportAdapter(
        private val items: List<Report>,
        private val onClick: (Report) -> Unit,
        private val onLongClick: (Report) -> Unit
    ) : RecyclerView.Adapter<ReportAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val cbSelect   = view.findViewById<CheckBox>(R.id.cbSelect)
            val tvTitle    = view.findViewById<TextView>(R.id.tvCardTitle)
            val tvBadge    = view.findViewById<TextView>(R.id.tvCardBadge)
            val tvSubtitle = view.findViewById<TextView>(R.id.tvCardSubtitle)
            val tvDesc     = view.findViewById<TextView>(R.id.tvCardDesc)
            val tvDept     = view.findViewById<TextView>(R.id.tvCardDept)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_report_card, parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val r     = items[pos]
            val isSos = r.isSos
            val dateStr = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(r.timestamp))

            // Checkbox visibility + state
            h.cbSelect.visibility = if (selectionMode) View.VISIBLE else View.GONE
            h.cbSelect.isChecked  = selectedItems.contains(r.id)

            // Card highlight when selected
            (h.itemView as androidx.cardview.widget.CardView).setCardBackgroundColor(
                if (selectedItems.contains(r.id)) 0xFF3a1a1a.toInt() else 0xFF252525.toInt()
            )

            if (isSos) {
                h.tvTitle.text    = "SOS: ${r.userName ?: "Unknown"}"
                h.tvSubtitle.text = (if (r.hasLocation) "${"%.4f".format(r.latitude)}, ${"%.4f".format(r.longitude)} · " else "") + "$dateStr · SOS"
                h.tvDesc.text     = r.description?.takeIf { it.isNotBlank() } ?: "SOS Emergency"
                h.tvDept.text     = "SOS Request"
                val (txt, col) = if (r.statusOrPending.isResolved) Pair("Resolved", 0xFF4CAF50.toInt()) else Pair("SOS", 0xFFFF3B30.toInt())
                h.tvBadge.text = txt; h.tvBadge.setTextColor(col)
            } else {
                val userName = r.userName?.takeIf { it.isNotBlank() } ?: "User #${(r.userId ?: r.id).takeLast(6)}"
                h.tvTitle.text    = r.victimName?.takeIf { it.isNotBlank() }?.let { "$userName · $it" } ?: userName
                h.tvSubtitle.text = "${r.address ?: "Unknown location"} · $dateStr · ${r.typeLabel}"
                h.tvDesc.text     = r.description?.takeIf { it.isNotBlank() } ?: "Emergency report filed."
                h.tvDept.text     = "${r.respondersLabel()} – ${getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department","")}"
                val status = r.statusOrPending
                val (txt, col) = when (status) {
                    ReportStatus.COMPLETED  -> Pair(status.displayName, 0xFF4CAF50.toInt())
                    ReportStatus.RESPONDING -> Pair(status.displayName, 0xFFFF9800.toInt())
                    ReportStatus.IMMEDIATE, ReportStatus.PENDING -> Pair(r.typeLabel, 0xFFEE5533.toInt())
                    else -> Pair(status.displayName, 0xFF888888.toInt())
                }
                h.tvBadge.text = txt; h.tvBadge.setTextColor(col)
            }

            h.itemView.setOnClickListener      { onClick(r) }
            h.itemView.setOnLongClickListener  { onLongClick(r); true }
        }
    }
}
