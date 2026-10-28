package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCcRequestBinding
import com.rescuecircle.databinding.ItemCccChoiceBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.Areas
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.ui.admin.reports.ReportCardFormat
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Command Center's page for one request (artboard 3 of the design): what it says, where it is, and which
 * barangay admin to hand it to for verification ([com.rescuecircle.repository.ReportRepository.assignTo]).
 * The admin finds it in their list; the app sends no push alert.
 */
class CcRequestActivity : AppCompatActivity() {
    private lateinit var b: ActivityCcRequestBinding
    private val repository = FirestoreReportRepository()
    private val accounts = FirestoreAccountRepository()
    private var report: Report? = null
    private var picked: AdminSummary? = null
    private val rows = mutableListOf<Pair<AdminSummary, ItemCccChoiceBinding>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The role is read from Firestore at sign-in; only the Command Center hands requests out
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        MapConfig.apply(this)
        b = ActivityCcRequestBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnAssign.setOnClickListener { assign() }
        b.btnActions.setOnClickListener { report?.let { startActivity(CcExtras.intent(this, CcVerifyActivity::class.java, it)) } }
        b.btnMore.setOnClickListener { report?.let { showActions(it) } }

        lifecycleScope.launch {
            val r = try { CcExtras.load(intent) } catch (e: Exception) { null }
            if (r == null) { Toast.makeText(this@CcRequestActivity, "Report not found", Toast.LENGTH_SHORT).show(); finish(); return@launch }
            report = r
            bind(r)
            loadAdmins(r)
        }
    }

    private fun bind(r: Report) {
        val date = SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.getDefault()).format(Date(r.timestamp))
            .replace("AM", "am").replace("PM", "pm")
        val card = ReportCardFormat.detailCard(r, date, ago(System.currentTimeMillis() - r.timestamp))
        b.tvCaption.text = "${if (r.isSos) "SOS request" else "Incident report"} #${r.id.takeLast(8)}"
        b.tvTitle.text = if (r.isSos) r.label ?: "SOS" else r.typeLabel
        b.tvVictim.text = card.victim
        b.tvStatus.text = if (r.verification.isVerified) r.verification.displayName else "Unverified"
        b.tvReported.text = card.reported; b.tvElapsed.text = card.elapsed
        b.tvPlace.text = card.place; b.tvDescription.text = card.description
        // A completed request is a record: nothing on this page changes it any more
        val open = r.statusOrPending != ReportStatus.COMPLETED
        val editing = if (open) View.VISIBLE else View.GONE
        listOf(b.tvAssignHeading, b.adminList, b.btnMore, b.btnActions, b.btnAssign, b.btnAssign.parent as View).forEach { it.visibility = editing }
        if (!open) b.tvNoAdmins.visibility = View.GONE

        val lat = r.latitude; val lon = r.longitude
        if (!r.hasLocation || lat == null || lon == null) { b.mapBox.visibility = View.GONE; b.tvGps.visibility = View.GONE; return }
        b.tvGps.text = "GPS ${"%.4f".format(Locale.US, lat)}, ${"%.4f".format(Locale.US, lon)}"
        val at = GeoPoint(lat, lon)
        b.reqMap.apply {
            setTileSource(MapConfig.tileSource)
            MapConfig.addAttribution(this)
            controller.setZoom(17.0); controller.setCenter(at)
            overlays.add(Marker(this).apply {
                position = at; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = ContextCompat.getDrawable(context, R.drawable.ic_ccc_case_req)
            })
            setOnTouchListener { _, _ -> true }   // a preview, not a map to pan
        }
    }

    /** "2 min ago", as the design words it. */
    private fun ago(ms: Long): String {
        val min = ms / 60_000
        return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 1440 -> "${min / 60} h ago"; else -> "${min / 1440} d ago" }
    }

    /** Approved barangay admins, nearest to the report first. */
    private fun loadAdmins(r: Report) {
        if (r.statusOrPending == ReportStatus.COMPLETED) return
        lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, "Couldn't load the admins. ${ErrorText.of(e)}", Toast.LENGTH_LONG).show(); return@launch
            }
            val areas = CoverageArea.barangays(this@CcRequestActivity)
            val lat = r.latitude; val lon = r.longitude
            val ranked = admins.filter { it.approved && it.barangay != null }.map { a ->
                val c = areas.firstOrNull { it.name.equals(a.barangay, ignoreCase = true) }?.let { Areas.centroid(it) }
                a to if (c != null && r.hasLocation && lat != null && lon != null) GeoUtils.distanceMeters(lat, lon, c.first, c.second) else null
            }.sortedBy { it.second ?: Double.MAX_VALUE }
            b.tvNoAdmins.visibility = if (ranked.isEmpty()) View.VISIBLE else View.GONE
            ranked.forEach { (a, d) ->
                val row = ItemCccChoiceBinding.inflate(layoutInflater, b.adminList, false)
                row.tvName.text = a.name
                row.tvSub.text = "Brgy. ${a.barangay}"
                row.tvDist.text = d?.let { distanceText(it) }.orEmpty()
                row.root.setOnClickListener { select(a) }
                b.adminList.addView(row.root)
                rows += a to row
            }
            ranked.firstOrNull { it.first.id == r.assignedTo }?.let { select(it.first) }   // the one it is with now
        }
    }

    /** The radio the design draws: a 16 px ring, filled white with a 5 px red edge when chosen. */
    private fun select(a: AdminSummary) {
        picked = a
        rows.forEach { (admin, row) ->
            val on = admin.id == a.id
            row.root.setBackgroundResource(if (on) R.drawable.bg_ccc_row_on else R.drawable.bg_ccc_row)
            row.ind.setBackgroundResource(if (on) R.drawable.bg_ccc_radio_on else R.drawable.bg_ccc_radio_off)
        }
    }

    /** The rarer actions: pin the barangay, or close the request. Verifying has its own button. */
    private fun showActions(r: Report) {
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("More actions")
            .setItems(arrayOf("Set barangay", "Mark complete")) { _, which ->
                if (which == 0) pickBarangay(r) else markComplete(r)
            }.setNegativeButton("Close", null).show()
    }

    /** GPS can drift across a border, so after asking the reporter where they are the barangay can be pinned; the first entry hands it back to GPS. */
    private fun pickBarangay(r: Report) {
        val areas = CoverageArea.barangays(this)
        if (areas.isEmpty()) { Toast.makeText(this, "Barangay map missing", Toast.LENGTH_LONG).show(); return }
        val names = areas.map { it.name }.sorted()
        val gps = Areas.barangayOf(areas, r.copy(barangay = null)) ?: "no location"
        val items = (listOf("Use GPS location ($gps)" + if (r.barangay == null) "  ✓" else "") +
            names.map { if (it == r.barangay) "$it  ✓" else it }).toTypedArray()
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Barangay")
            .setItems(items) { _, which -> saveBarangay(r, names.getOrNull(which - 1)) }
            .setNegativeButton("Back") { _, _ -> showActions(r) }.show()
    }

    private fun saveBarangay(r: Report, barangay: String?) = change("Saved", r) { repository.setBarangay(r, barangay) }

    private fun markComplete(r: Report) = change("Marked as completed", r) { repository.markCompleted(r) }

    /** Runs a write on [r], then reloads this page so it shows the result. */
    private fun change(done: String, r: Report, write: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                write()
                Toast.makeText(this@CcRequestActivity, done, Toast.LENGTH_SHORT).show()
                report = CcExtras.load(intent)?.also { bind(it) } ?: r
            } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun assign() {
        val a = picked
        val r = report ?: return
        if (a == null) { Toast.makeText(this, "Pick a barangay admin first", Toast.LENGTH_SHORT).show(); return }
        b.btnAssign.isEnabled = false
        lifecycleScope.launch {
            try {
                repository.assignTo(r, a.id, a.name)
                Toast.makeText(this@CcRequestActivity, "Assigned to ${a.name}", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
                b.btnAssign.isEnabled = true
            }
        }
    }

    override fun onResume() { super.onResume(); if (::b.isInitialized) b.reqMap.onResume() }
    override fun onPause() { super.onPause(); if (::b.isInitialized) b.reqMap.onPause() }
    override fun onDestroy() { super.onDestroy(); if (::b.isInitialized) b.reqMap.onDetach() }

    private fun distanceText(m: Double) = if (m < 1000) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000)
}
