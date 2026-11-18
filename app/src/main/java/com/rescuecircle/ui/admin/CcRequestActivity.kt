package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.model.Verification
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
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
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
    private val selected = mutableSetOf<String>()   // barangay names ticked for assigning
    private val rows = mutableListOf<Pair<String, ItemCccChoiceBinding>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.rescuecircle.routing.graph.PlaceLabel.preload(this)   // street names come from the bundled map; load it before the first card is drawn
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
            val r = loadRequestOrClose() ?: return@launch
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
        // Who reported it; with no name given, where it is from
        b.tvVictim.text = if (r.isSos) card.victim
            else r.victimName?.takeIf { it.isNotBlank() } ?: r.userName?.takeIf { it.isNotBlank() } ?: ReportCardFormat.whereFrom(r)
        report = r; refreshSelection()   // the red button follows the status: greyed out until the request is verified
        b.tvStatus.text = if (r.verification.isVerified) r.verification.displayName else "Unverified"
        b.statusDot.setBackgroundResource(when (r.verification) {   // the same colours as the Verify page's result buttons
            Verification.CONFIRMED -> R.drawable.bg_ccc_dot_ok
            Verification.FALSE_ALARM -> R.drawable.bg_ccc_dot_false
            Verification.UNREACHABLE -> R.drawable.bg_ccc_dot_none
            Verification.WRONG_NUMBER -> R.drawable.bg_ccc_dot_wrong
            else -> R.drawable.bg_ccc_dot_false
        })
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
            overlays.clear(); MapConfig.addAttribution(this)
            overlays.add(Marker(this).apply {
                position = at; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = ContextCompat.getDrawable(context, R.drawable.ic_ccc_case_req)
            })
            setOnTouchListener { _, _ -> true }   // a preview, not a map to pan
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** "2 min ago", as the design words it. */
    private fun ago(ms: Long): String {
        val min = ms / 60_000
        return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 1440 -> "${min / 60} h ago"; else -> "${min / 1440} d ago" }
    }

    /**
     * Every barangay, nearest to the report first, with its representative admin. A barangay with no approved admin
     * is greyed out and cannot be picked; any number of the others can be ticked.
     */
    private fun loadAdmins(r: Report) {
        if (r.statusOrPending == ReportStatus.COMPLETED) return
        lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, "Couldn't load the admins. ${ErrorText.of(e)}", Toast.LENGTH_LONG).show(); return@launch
            }.filter { it.approved && it.barangay != null }
            val lat = r.latitude; val lon = r.longitude
            // Where the Command Center dragged each barangay's box on the website; a barangay not moved uses its outline's middle
            val moved = try {
                FirebaseFirestore.getInstance().collection("barangay_positions").get().await().documents.mapNotNull { d ->
                    val la = d.getDouble("latitude"); val lo = d.getDouble("longitude")
                    if (la != null && lo != null) d.id to (la to lo) else null
                }.toMap()
            } catch (e: Exception) { emptyMap() }   // offline or not allowed: fall back to the outline middles
            val halls = CoverageArea.barangays(this@CcRequestActivity).map { area ->
                val c = moved[area.name] ?: Areas.centroid(area)
                val meters = if (c != null && r.hasLocation && lat != null && lon != null) GeoUtils.distanceMeters(lat, lon, c.first, c.second) else null
                val people = admins.filter { it.barangay.equals(area.name, ignoreCase = true) }
                Triple(area.name, people, meters)
            }.sortedWith(compareBy({ it.second.isEmpty() }, { it.third ?: Double.MAX_VALUE }))   // barangays with an admin first
            b.adminList.removeAllViews(); rows.clear()
            b.tvNoAdmins.visibility = View.GONE
            halls.forEach { (name, people, meters) ->
                val row = ItemCccChoiceBinding.inflate(layoutInflater, b.adminList, false)
                row.ind.layoutParams = (row.ind.layoutParams as LinearLayout.LayoutParams).apply { width = dp(22); height = dp(22); marginEnd = dp(12) }
                row.tvName.text = "Brgy. $name"
                row.tvSub.text = people.joinToString(" · ") { it.name }.ifEmpty { "No admin yet" }
                row.tvDist.text = meters?.let { distanceText(it) }.orEmpty()
                val enabled = people.isNotEmpty()
                row.root.alpha = if (enabled) 1f else 0.4f   // no admin there: greyed out like a disabled button
                if (enabled) row.root.setOnClickListener { if (!selected.remove(name)) selected.add(name); refreshSelection() }
                b.adminList.addView(row.root)
                rows += name to row
                if (enabled && name in r.sentTo) selected.add(name)   // the ones it was already sent to
            }
            refreshSelection()
        }
    }

    /** Ticks the chosen barangays and words the red button for what it will do. */
    private fun refreshSelection() {
        rows.forEach { (name, row) ->
            val on = name in selected
            row.root.setBackgroundResource(if (on) R.drawable.bg_ccc_row_on else R.drawable.bg_ccc_row)
            row.ind.setBackgroundResource(if (on) R.drawable.bg_ccc_check_on else R.drawable.bg_ccc_check_off)
            row.ind.text = if (on) "✓" else ""
        }
        val n = selected.size
        val ready = n > 0 && report?.verification?.isVerified == true   // an unverified request is verified first, then handed on
        b.btnAssign.isEnabled = ready
        b.btnAssign.alpha = if (ready) 1f else 0.45f
        b.btnAssign.text = if (n > 1) "Assign and notify $n admins" else "Assign and notify admin"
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
        val r = report ?: return
        val names = rows.map { it.first }.filter { it in selected }   // nearest first
        if (names.isEmpty()) { Toast.makeText(this, "Pick a barangay first", Toast.LENGTH_SHORT).show(); return }
        if (!r.verification.isVerified) { Toast.makeText(this, "Verify the request first", Toast.LENGTH_SHORT).show(); return }
        b.btnAssign.isEnabled = false
        lifecycleScope.launch {
            try {
                repository.sendTo(r, names)   // each selected barangay's admin sees it in their list
                Toast.makeText(this@CcRequestActivity, "Assigned to ${names.size} ${if (names.size == 1) "barangay" else "barangays"}", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
                refreshSelection()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::b.isInitialized) return
        b.reqMap.onResume()
        // Coming back from Verify: show the result it just saved
        if (report != null) lifecycleScope.launch { CcExtras.load(intent)?.let { report = it; bind(it) } }
    }
    override fun onPause() { super.onPause(); if (::b.isInitialized) b.reqMap.onPause() }
    override fun onDestroy() { super.onDestroy(); if (::b.isInitialized) b.reqMap.onDetach() }

    private fun distanceText(m: Double) = if (m < 1000) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000)
}
