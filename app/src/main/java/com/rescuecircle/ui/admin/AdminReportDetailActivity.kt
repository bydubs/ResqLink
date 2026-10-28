package com.rescuecircle.ui.admin

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.DialogReportDetailBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.ui.admin.reports.ReportCardFormat
import com.rescuecircle.utils.PhotoCodec
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One report or SOS in full (opened from the reports list); the expand button on the map opens Live Tracking. */
class AdminReportDetailActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ID = "report_id"
        const val EXTRA_SOS = "is_sos"
    }

    private lateinit var v: DialogReportDetailBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        v = DialogReportDetailBinding.inflate(layoutInflater)
        v.root.setBackgroundColor(Color.parseColor("#0E1626"))
        setContentView(v.root)
        v.btnClose.setOnClickListener { finish() }

        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) { finish(); return }
        lifecycleScope.launch {
            val r = try { FirestoreReportRepository().getReport(id, intent.getBooleanExtra(EXTRA_SOS, false)) } catch (e: Exception) { null }
            if (r == null) { Toast.makeText(this@AdminReportDetailActivity, "Couldn't load this report", Toast.LENGTH_LONG).show(); finish(); return@launch }
            show(r)
        }
    }

    private fun show(r: Report) {
        val dateStr = SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.getDefault()).format(Date(r.timestamp))
        val ago = DateUtils.getRelativeTimeSpanString(r.timestamp, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
        val card = ReportCardFormat.detailCard(r, dateStr, ago)
        v.tvHeading.text = card.heading; v.tvTitle.text = card.title
        v.tvVictim.text = card.victim; v.tvAgency.text = card.agency
        v.tvReported.text = card.reported; v.tvElapsed.text = card.elapsed
        v.tvStatus.text = card.status; v.tvVerified.text = card.verified
        v.tvPlace.text = card.place; v.tvGps.text = card.gps
        v.tvDescription.text = card.description
        v.tvHistory.text = ReportCardFormat.history(r) { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(it)) }.joinToString("\n")
        val barangays = CoverageArea.barangays(this)
        v.tvBarangay.text = ReportCardFormat.barangayLine(r, barangays).trim()
        v.tvBarangay.visibility = if (v.tvBarangay.text.isEmpty()) View.GONE else View.VISIBLE
        r.photo?.let { p -> PhotoCodec.decode(p)?.let { v.ivPhoto.setImageBitmap(it); v.ivPhoto.visibility = View.VISIBLE } }

        v.btnExpand.setOnClickListener { startActivity(Intent(this, AdminTrackingActivity::class.java).putExtra("report_id", r.id)) }

        val lat = r.latitude; val lon = r.longitude
        if (!r.hasLocation || lat == null || lon == null) {
            v.mapBox.visibility = View.GONE
            return
        }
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

        // The nearest station arrives after the card is up; it is left out when offline or on error.
        lifecycleScope.launch {
            val centers = try { withTimeoutOrNull(4000) { FirestoreCommandCenterRepository().all() } } catch (e: Exception) { null } ?: return@launch
            val nearest = CommandCenters.nearest(centers, r, barangays) ?: return@launch
            v.tvNearest.text = "Nearest station: ${nearest.label}"; v.tvNearest.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() { v.detailMap.onDetach(); super.onDestroy() }
}
