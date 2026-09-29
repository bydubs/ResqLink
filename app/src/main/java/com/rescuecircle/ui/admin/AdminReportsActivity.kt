package com.rescuecircle.ui.admin

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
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
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminReportsBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminReportsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminReportsBinding
    private val db = FirebaseFirestore.getInstance()
    private var currentFilter = "all"
    private var isSosFilter   = false

    private val reportDocs    = mutableListOf<DocumentSnapshot>()
    private val reportIsSos   = mutableListOf<Boolean>()
    private val selectedItems = mutableSetOf<String>()
    private var selectionMode = false
    private lateinit var adapter: ReportAdapter
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminReportsBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ReportAdapter(reportDocs, reportIsSos,
            onClick    = { doc, isSos -> onCardClick(doc, isSos) },
            onLongClick = { doc -> enterSelectionMode(doc) }
        )
        b.rvReports.layoutManager = LinearLayoutManager(this)
        b.rvReports.adapter = adapter

        b.btnCancelSelection.setOnClickListener { exitSelectionMode() }
        b.btnDeleteSelected.setOnClickListener  { confirmDeleteSelected() }

        setupFilters()
        loadReports()
        setupBottomNav()
    }

    override fun onResume() { super.onResume(); loadReports() }

    // ── Selection mode ────────────────────────────────────────────────────────
    private fun enterSelectionMode(doc: DocumentSnapshot) {
        selectionMode = true
        selectedItems.clear()
        selectedItems.add(doc.id)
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

    private fun onCardClick(doc: DocumentSnapshot, isSos: Boolean) {
        if (selectionMode) {
            if (selectedItems.contains(doc.id)) selectedItems.remove(doc.id)
            else selectedItems.add(doc.id)
            if (selectedItems.isEmpty()) exitSelectionMode()
            else updateSelectionUI()
            adapter.notifyDataSetChanged()
        } else {
            showReportDetail(doc, isSos)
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
            for (docId in toDelete) {
                val idx = reportDocs.indexOfFirst { it.id == docId }
                val isSos = reportIsSos.getOrElse(idx) { false }
                val collection = if (isSos) "sos_requests" else "reports"
                try {
                    db.collection(collection).document(docId).delete().await()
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
            b.filterAll       to "all",
            b.filterCompleted to "completed",
            b.filterActive    to "active",
            b.filterFire      to "fire",
            b.filterCrime     to "crime",
            b.filterSos       to "sos"
        )
        val allViews = filters.keys.toList()
        filters.forEach { (view, type) ->
            view.setOnClickListener {
                allViews.forEach { it.setBackgroundResource(R.drawable.bg_filter_inactive); (it as TextView).setTextColor(0xFF888888.toInt()) }
                view.setBackgroundResource(R.drawable.bg_filter_active); (view as TextView).setTextColor(0xFFFFFFFF.toInt())
                currentFilter = type; isSosFilter = (type == "sos"); loadReports()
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
                reportDocs.clear(); reportIsSos.clear()

                if (isSosFilter) {
                    val snap = db.collection("sos_requests").limit(50).get().await()
                    reportDocs.addAll(snap.documents.sortedByDescending { it.getLong("timestamp") ?: 0L })
                    repeat(reportDocs.size) { reportIsSos.add(true) }
                } else {
                    when (currentFilter) {
                        "all" -> {
                            reportDocs.addAll(db.collection("reports").orderBy("timestamp", Query.Direction.DESCENDING).limit(50).get().await().documents)
                            repeat(reportDocs.size) { reportIsSos.add(false) }
                        }
                        "completed" -> {
                            reportDocs.addAll(db.collection("reports").whereEqualTo("status","completed").limit(50).get().await().documents.sortedByDescending { it.getLong("timestamp") ?: 0L })
                            repeat(reportDocs.size) { reportIsSos.add(false) }
                        }
                        "active" -> {
                            val p = db.collection("reports").whereEqualTo("status","pending").limit(20).get().await()
                            val r = db.collection("reports").whereEqualTo("status","responding").limit(20).get().await()
                            val i = db.collection("reports").whereEqualTo("status","immediate").limit(20).get().await()
                            reportDocs.addAll((p.documents + r.documents + i.documents).sortedByDescending { it.getLong("timestamp") ?: 0L })
                            repeat(reportDocs.size) { reportIsSos.add(false) }
                        }
                        "fire"  -> { reportDocs.addAll(db.collection("reports").whereEqualTo("type","fire").limit(50).get().await().documents.sortedByDescending { it.getLong("timestamp") ?: 0L }); repeat(reportDocs.size) { reportIsSos.add(false) } }
                        "crime" -> { reportDocs.addAll(db.collection("reports").whereEqualTo("type","crime").limit(50).get().await().documents.sortedByDescending { it.getLong("timestamp") ?: 0L }); repeat(reportDocs.size) { reportIsSos.add(false) } }
                        else -> {
                            reportDocs.addAll(db.collection("reports").orderBy("timestamp", Query.Direction.DESCENDING).limit(50).get().await().documents)
                            repeat(reportDocs.size) { reportIsSos.add(false) }
                        }
                    }
                }

                b.reportsLoading.visibility = View.GONE
                if (reportDocs.isEmpty()) { b.tvNoReports.visibility = View.VISIBLE }
                else { b.rvReports.visibility = View.VISIBLE; adapter.notifyDataSetChanged() }

            } catch (e: Exception) {
                b.reportsLoading.visibility = View.GONE
                b.tvNoReports.text = "Failed to load reports"; b.tvNoReports.visibility = View.VISIBLE
            }
        }
    }

    // ── Detail dialog ─────────────────────────────────────────────────────────
    private fun showReportDetail(doc: DocumentSnapshot, isSos: Boolean) {
        val ts      = doc.getLong("timestamp") ?: 0L
        val dateStr = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(ts))
        val lat = doc.getDouble("latitude"); val lon = doc.getDouble("longitude")
        val locLine = if (lat != null && lon != null) "Loc: ${"%.5f".format(lat)}, ${"%.5f".format(lon)}" else "Location unavailable"
        val collection = if (isSos) "sos_requests" else "reports"
        val title: String; val message: String
        if (isSos) {
            title   = "SOS — ${doc.getString("userName") ?: "Unknown"}"
            message = "$locLine\nTime: $dateStr\nStatus: ${doc.getString("status") ?: "pending"}\n\n${doc.getString("reason") ?: "SOS Emergency"}"
        } else {
            val userName  = doc.getString("userName")?.takeIf { it.isNotBlank() } ?: "User #${(doc.getString("userId") ?: doc.id).takeLast(6)}"
            val type      = doc.getString("type") ?: "Incident"
            val status    = doc.getString("status") ?: "pending"
            val statusLabel = when (status) { "completed"->"Completed";"responding"->"Responding";"immediate"->"Immediate";else->"Pending" }
            val responders = @Suppress("UNCHECKED_CAST") (doc.get("responders") as? List<String>)?.joinToString(", ") ?: doc.getString("department") ?: "—"
            title   = "$userName — ${type.replaceFirstChar { it.uppercase() }}"
            message = "$locLine\nType: ${type.replaceFirstChar{it.uppercase()}}\nResponders: $responders\nStatus: $statusLabel\nTime: $dateStr\nVictim: ${doc.getString("victimName")?:"—"}\nContact: ${doc.getString("victimContact")?:"—"}\n\n${doc.getString("description")?:"Emergency report filed."}"
        }
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Track") { _, _ -> startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", doc.id)) }
            .setNeutralButton("Mark Complete") { _, _ ->
                db.collection(collection).document(doc.id).update("status","completed")
                    .addOnSuccessListener { Toast.makeText(this,"Marked as completed",Toast.LENGTH_SHORT).show(); loadReports() }
                    .addOnFailureListener { Toast.makeText(this,"Failed: ${it.message}",Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Close", null).show()
    }

    // ── Bottom nav ────────────────────────────────────────────────────────────
    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_reports
        b.adminBottomNav.setOnItemSelectedListener {
            when (it.itemId) {
                R.id.admin_nav_home     -> { startActivity(Intent(this, AdminDashboardActivity::class.java)); true }
                R.id.admin_nav_reports  -> true
                R.id.admin_nav_tracking -> { startActivity(Intent(this, AdminTrackingActivity::class.java)); true }
                R.id.admin_nav_settings -> { startActivity(Intent(this, AdminSettingsActivity::class.java)); true }
                else -> false
            }
        }
    }

    // ── RecyclerView Adapter ──────────────────────────────────────────────────
    inner class ReportAdapter(
        private val docs: List<DocumentSnapshot>,
        private val isSosList: List<Boolean>,
        private val onClick: (DocumentSnapshot, Boolean) -> Unit,
        private val onLongClick: (DocumentSnapshot) -> Unit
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

        override fun getItemCount() = docs.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val doc   = docs[pos]
            val isSos = isSosList.getOrElse(pos) { false }
            val ts      = doc.getLong("timestamp") ?: 0L
            val dateStr = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ts))
            val lat = doc.getDouble("latitude"); val lon = doc.getDouble("longitude")

            // Checkbox visibility + state
            h.cbSelect.visibility = if (selectionMode) View.VISIBLE else View.GONE
            h.cbSelect.isChecked  = selectedItems.contains(doc.id)

            // Card highlight when selected
            (h.itemView as androidx.cardview.widget.CardView).setCardBackgroundColor(
                if (selectedItems.contains(doc.id)) 0xFF3a1a1a.toInt() else 0xFF252525.toInt()
            )

            if (isSos) {
                val userName = doc.getString("userName") ?: "Unknown"
                val status   = doc.getString("status") ?: "pending"
                h.tvTitle.text    = "SOS: $userName"
                h.tvSubtitle.text = (if (lat != null && lon != null) "${"%.4f".format(lat)}, ${"%.4f".format(lon)} · " else "") + "$dateStr · SOS"
                h.tvDesc.text     = doc.getString("reason")?.takeIf { it.isNotBlank() } ?: "SOS Emergency"
                h.tvDept.text     = "SOS Request"
                val (txt, col) = if (status in listOf("completed","acknowledged")) Pair("Resolved", 0xFF4CAF50.toInt()) else Pair("SOS", 0xFFFF3B30.toInt())
                h.tvBadge.text = txt; h.tvBadge.setTextColor(col)
            } else {
                val userName = doc.getString("userName")?.takeIf { it.isNotBlank() } ?: "User #${(doc.getString("userId") ?: doc.id).takeLast(6)}"
                val type     = doc.getString("type") ?: "Incident"
                val status   = doc.getString("status") ?: "pending"
                val address  = doc.getString("address") ?: "Unknown location"
                val responders = @Suppress("UNCHECKED_CAST") (doc.get("responders") as? List<String>)?.joinToString(", ") ?: doc.getString("department") ?: "—"
                h.tvTitle.text    = doc.getString("victimName")?.takeIf { it.isNotBlank() }?.let { "$userName · $it" } ?: userName
                h.tvSubtitle.text = "$address · $dateStr · ${type.replaceFirstChar { it.uppercase() }}"
                h.tvDesc.text     = doc.getString("description")?.takeIf { it.isNotBlank() } ?: "Emergency report filed."
                h.tvDept.text     = "$responders – ${getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department","")}"
                val (txt, col) = when (status) {
                    "completed"           -> Pair("Completed",  0xFF4CAF50.toInt())
                    "responding"          -> Pair("Responding", 0xFFFF9800.toInt())
                    "immediate","pending" -> Pair(type.replaceFirstChar { it.uppercase() }, 0xFFEE5533.toInt())
                    else -> Pair(status.replaceFirstChar { it.uppercase() }, 0xFF888888.toInt())
                }
                h.tvBadge.text = txt; h.tvBadge.setTextColor(col)
            }

            h.itemView.setOnClickListener      { onClick(doc, isSos) }
            h.itemView.setOnLongClickListener  { onLongClick(doc); true }
        }
    }
}
