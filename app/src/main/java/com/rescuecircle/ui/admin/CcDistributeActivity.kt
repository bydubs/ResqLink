package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.os.Bundle
import android.util.TypedValue
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityCcDistributeBinding
import com.rescuecircle.databinding.ItemCccChoiceBinding
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.launch
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

/**
 * Artboard 5 of the design: the Command Center sends a verified report to the barangays nearest to it. The
 * nearest few are listed with the admins assigned there, the two nearest are ticked, and Send writes them to the
 * report ([com.rescuecircle.repository.ReportRepository.sendTo]). Their admins see it, with the caller's location.
 */
class CcDistributeActivity : AppCompatActivity() {
    private lateinit var b: ActivityCcDistributeBinding
    private val repository = FirestoreReportRepository()
    private val accounts = FirestoreAccountRepository()
    private var report: Report? = null
    private val selected = linkedSetOf<String>()
    private val rows = mutableListOf<Pair<String, ItemCccChoiceBinding>>()

    private class Hall(val area: AreaBorder, val lat: Double, val lon: Double, val meters: Double)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AdminScope.isCommandCenter(this)) { finish(); return }
        MapConfig.apply(this)
        b = ActivityCcDistributeBinding.inflate(layoutInflater)
        setContentView(b.root)
        window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(android.view.Gravity.BOTTOM)
        setFinishOnTouchOutside(true)
        b.btnBack.setOnClickListener { finish() }
        b.btnSend.setOnClickListener { send() }

        lifecycleScope.launch {
            var failure: Exception? = null
            val r = try { CcExtras.load(intent) } catch (e: Exception) { failure = e; null }
            if (r == null) { Toast.makeText(this@CcDistributeActivity, failure?.let { ErrorText.of(it) } ?: "That request no longer exists", Toast.LENGTH_LONG).show(); finish(); return@launch }
            val lat = r.latitude; val lon = r.longitude
            if (!r.hasLocation || lat == null || lon == null) {
                Toast.makeText(this@CcDistributeActivity, "This report has no location to rank barangays by", Toast.LENGTH_LONG).show(); finish(); return@launch
            }
            report = r
            b.tvCaption.text = "Verified · ${r.label ?: r.typeLabel} · Case #${r.id.takeLast(8)}"
            b.tvTitle.text = "Nearest Barangays"
            val admins = try { accounts.admins() } catch (e: Exception) { emptyList() }
            val halls = CoverageArea.barangays(this@CcDistributeActivity).mapNotNull { a ->
                Areas.centroid(a)?.let { c -> Hall(a, c.first, c.second, GeoUtils.distanceMeters(lat, lon, c.first, c.second)) }
            }.sortedBy { it.meters }
            drawMap(lat, lon, halls)
            drawRows(halls, admins)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** The case in red, 1, 2 and 3 km dashed rings, and a dashed blue line to each of the three nearest halls. */
    private fun drawMap(lat: Double, lon: Double, halls: List<Hall>) {
        val at = GeoPoint(lat, lon)
        val density = resources.displayMetrics.density
        b.distMap.apply {
            setTileSource(MapConfig.tileSource)
            MapConfig.addAttribution(this)
            controller.setZoom(14.0); controller.setCenter(at)
            listOf(1000.0 to 0xCCFF6B6BL, 2000.0 to 0x80FF6B6BL, 3000.0 to 0x4DFF6B6BL).forEach { (radius, color) ->
                overlays.add(Polygon(this).apply {
                    setPoints(Polygon.pointsAsCircle(at, radius))
                    fillPaint.color = Color.TRANSPARENT
                    outlinePaint.color = color.toInt(); outlinePaint.strokeWidth = 1.5f * density
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
                })
            }
            overlays.add(RingLabels(at, density))
            halls.take(3).forEach { h ->
                overlays.add(Polyline(this).apply {
                    setPoints(listOf(at, GeoPoint(h.lat, h.lon)))
                    outlinePaint.color = 0xFF5A9BFF.toInt(); outlinePaint.strokeWidth = 2f * density
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
                })
            }
            halls.forEach { h ->
                overlays.add(Marker(this).apply {
                    position = GeoPoint(h.lat, h.lon); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = ContextCompat.getDrawable(context, R.drawable.ic_ccc_hall); title = "Brgy. ${h.area.name}"
                })
            }
            overlays.add(Marker(this).apply {
                position = at; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = ContextCompat.getDrawable(context, R.drawable.ic_ccc_case_dist)
            })
            setOnTouchListener { _, _ -> true }   // a preview of where the barangays are
            val pts = listOf(at) + halls.take(3).map { GeoPoint(it.lat, it.lon) }
            post { zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.5f), false) }
        }
    }

    /** "1 km" and "2 km" in #ffb3b0 just above the top of their rings, as the design labels them. */
    private class RingLabels(private val center: GeoPoint, private val density: Float) : Overlay() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB3B0.toInt(); textSize = 10f * density }
        private val pt = Point()
        override fun draw(c: Canvas, map: MapView, shadow: Boolean) {
            if (shadow) return
            listOf(1000.0 to "1 km", 2000.0 to "2 km").forEach { (r, text) ->
                map.projection.toPixels(center.destinationPoint(r, 0.0), pt)
                c.drawText(text, pt.x + 5f * density, pt.y - 4f * density, paint)
            }
        }
    }

    private fun drawRows(halls: List<Hall>, admins: List<AdminSummary>) {
        halls.forEachIndexed { i, h ->
            val row = ItemCccChoiceBinding.inflate(layoutInflater, b.hallList, false)
            val people = admins.filter { it.barangay.equals(h.area.name, ignoreCase = true) }.joinToString(" · ") { it.name }
            // The check box is 22 px with a 12 px gap; names and distances are 16 px here
            row.ind.layoutParams = (row.ind.layoutParams as android.widget.LinearLayout.LayoutParams).apply { width = dp(22); height = dp(22); marginEnd = dp(12) }
            row.tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            row.tvDist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            row.tvName.text = "Brgy. ${h.area.name}"
            row.tvSub.text = people.ifEmpty { "No admin yet" }
            row.tvDist.text = if (h.meters < 1000) "${h.meters.toInt()} m" else String.format(Locale.US, "%.1f km", h.meters / 1000)
            row.root.setOnClickListener { if (!selected.remove(h.area.name)) selected.add(h.area.name); refresh() }
            b.hallList.addView(row.root)
            rows += h.area.name to row
            if (i < 2) selected.add(h.area.name)
        }
        refresh()
    }

    private fun refresh() {
        rows.forEach { (name, row) ->
            val on = name in selected
            row.root.setBackgroundResource(if (on) R.drawable.bg_ccc_row_on else R.drawable.bg_ccc_row)
            row.ind.setBackgroundResource(if (on) R.drawable.bg_ccc_check_on else R.drawable.bg_ccc_check_off)
            row.ind.text = if (on) "✓" else ""
        }
        val n = selected.size
        b.tvSummary.text = if (n == 0) "Select at least one barangay" else "Each selected barangay sees it in its list with the caller location"
        b.btnSend.text = if (n == 0) "Choose a barangay" else "Send to $n ${if (n == 1) "barangay" else "barangays"}"
    }

    private fun send() {
        val r = report ?: return
        val names = rows.map { it.first }.filter { it in selected }   // nearest first
        if (names.isEmpty()) return
        b.btnSend.isEnabled = false
        lifecycleScope.launch {
            try {
                repository.sendTo(r, names)
                Toast.makeText(this@CcDistributeActivity, "Sent to ${names.size} ${if (names.size == 1) "barangay" else "barangays"}", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                Toast.makeText(this@CcDistributeActivity, ErrorText.of(e), Toast.LENGTH_LONG).show()
                b.btnSend.isEnabled = true
            }
        }
    }

    override fun onResume() { super.onResume(); if (::b.isInitialized) b.distMap.onResume() }
    override fun onPause() { super.onPause(); if (::b.isInitialized) b.distMap.onPause() }
    override fun onDestroy() { super.onDestroy(); if (::b.isInitialized) b.distMap.onDetach() }
}
