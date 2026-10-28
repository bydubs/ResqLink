package com.rescuecircle.ui.admin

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
        lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) {
                Toast.makeText(this@CcRequestActivity, "Failed to load admins: ${e.message}", Toast.LENGTH_LONG).show(); return@launch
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
                Toast.makeText(this@CcRequestActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                b.btnAssign.isEnabled = true
            }
        }
    }

    override fun onResume() { super.onResume(); if (::b.isInitialized) b.reqMap.onResume() }
    override fun onPause() { super.onPause(); if (::b.isInitialized) b.reqMap.onPause() }
    override fun onDestroy() { super.onDestroy(); if (::b.isInitialized) b.reqMap.onDetach() }

    private fun distanceText(m: Double) = if (m < 1000) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000)
}
