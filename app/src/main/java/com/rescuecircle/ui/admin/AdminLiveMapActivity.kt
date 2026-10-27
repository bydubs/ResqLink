package com.rescuecircle.ui.admin

import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityAdminLiveMapBinding
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.DashboardSummary
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.ui.admin.dashboard.DashboardMap
import com.rescuecircle.ui.admin.dashboard.IncidentRow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint

/**
 * The Home screen's Live Map expanded to the whole screen: a dot for every active incident, drawn
 * by the same [DashboardMap] (red SOS, orange fire, grey other), kept current by the same listeners.
 */
class AdminLiveMapActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminLiveMapBinding
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private lateinit var dashMap: DashboardMap
    private var sosSubscription: Subscription? = null
    private var reportsSubscription: Subscription? = null
    private var loadJob: Job? = null
    /** The map frames every dot once, on the first data; after that the admin's own panning stays. */
    private var framed = false
    private var points: List<GeoPoint> = emptyList()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)
        MapConfig.apply(this)
        b = ActivityAdminLiveMapBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.liveMapView.setTileSource(MapConfig.tileSource)
        b.liveMapView.setMultiTouchControls(true)
        b.liveMapView.isTilesScaledToDpi = true
        MapConfig.addAttribution(b.liveMapView)
        b.liveMapView.controller.setZoom(13.0)
        b.liveMapView.controller.setCenter(GeoPoint(14.5580, 121.0650)) // Taguig, until there are dots to frame

        dashMap = DashboardMap(b.liveMapView, this, repository, lifecycleScope)
        b.btnLiveMapBack.setOnClickListener { finish() }
        b.btnLiveMapFit.setOnClickListener { frame() }
    }

    override fun onResume() {
        super.onResume()
        b.liveMapView.onResume()
        // No direct load(): both listeners fire once on subscribe
        sosSubscription = repository.observePendingSos(
            onError = { e -> Log.e("AdminLiveMap", "SOS listener error: ${e.message}") }
        ) { load() }
        reportsSubscription = repository.observeActiveReports(
            onError = { e -> Log.e("AdminLiveMap", "Reports listener error: ${e.message}") }
        ) { load() }
    }

    override fun onPause() {
        super.onPause()
        b.liveMapView.onPause()
        sosSubscription?.cancel()
        reportsSubscription?.cancel()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                render(AdminScope.filter(this@AdminLiveMapActivity, repository.getActiveSos()), AdminScope.filter(this@AdminLiveMapActivity, repository.getActiveReports()))
            } catch (e: Exception) {
                Log.e("AdminLiveMap", "Error loading incidents: ${e.message}")
                b.tvLiveMapCount.text = "Couldn't load incidents"
            }
        }
    }

    private fun render(allSos: List<Report>, allReports: List<Report>) {
        val now = System.currentTimeMillis()
        val incidents = DashboardSummary.from(allSos, allReports, maxIncidents = Int.MAX_VALUE, now = now).incidents
        dashMap.clear()
        val found = mutableListOf<GeoPoint>()
        incidents.forEach { doc ->
            val lat = doc.latitude
            val lon = doc.longitude
            if (!doc.hasLocation || lat == null || lon == null) return@forEach
            dashMap.addDot(lat, lon, title = IncidentRow(doc, "", now).pinTitle, docId = doc.id, isSos = doc.isSos,
                userId = doc.userId ?: "", sinceTimestamp = doc.timestamp, type = doc.type?.raw ?: "")
            found += GeoPoint(lat, lon)
        }
        dashMap.invalidate()
        points = found
        val noLocation = incidents.size - found.size
        b.tvLiveMapCount.text = when {
            incidents.isEmpty() -> "No active incidents"
            noLocation > 0 -> "${incidents.size} active · $noLocation without a location"
            else -> "${incidents.size} active"
        }
        if (!framed && found.isNotEmpty()) { framed = true; frame() }
    }

    /** Zooms to fit every dot (or onto the one dot there is). */
    private fun frame() {
        val pts = points
        when {
            pts.isEmpty() -> return
            pts.size == 1 -> dashMap.focus(pts[0].latitude, pts[0].longitude)
            else -> b.liveMapView.post {
                b.liveMapView.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.4f), true)
            }
        }
    }
}
