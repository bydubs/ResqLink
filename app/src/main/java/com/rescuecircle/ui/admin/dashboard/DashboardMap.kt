package com.rescuecircle.ui.admin.dashboard

import com.rescuecircle.map.MapConfig
import android.content.Context
import android.graphics.Color
import android.graphics.DashPathEffect
import android.util.Log
import androidx.core.content.ContextCompat
import com.rescuecircle.R
import com.rescuecircle.model.IncidentType
import com.rescuecircle.repository.ReportRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/**
 * The Home map: a coloured dot for each active incident, and for an SOS the breadcrumb trail its
 * sender has left since. No routing here (that is Tracking's job), just a quick-glance picture of
 * what is active and where: red for SOS, orange for fire, grey for anything else.
 */
class DashboardMap(
    private val map: MapView,
    private val context: Context,
    private val repository: ReportRepository,
    private val scope: CoroutineScope
) {
    // The pin (fixed at the press point) and the trail, keyed by document id so several active SOS
    // signals can show at once.
    private val markers = mutableMapOf<String, Marker>()
    private val tracks = mutableMapOf<String, Polyline>()
    // Guards against a slow, in-flight track fetch from a previous redraw landing after a newer
    // one already cleared the map — otherwise a stale line for a resolved or superseded SOS
    // could be added and never cleaned up.
    private val trackRequestSeq = mutableMapOf<String, Int>()

    /** Removes every dot and trail, before a redraw. */
    fun clear() {
        map.overlays.clear()
        MapConfig.addAttribution(map)
        // overlays.clear() detached the Marker/Polyline objects — forget them too, so a still-active
        // SOS gets a freshly added marker/trail instead of silently reusing one that's off the map.
        markers.clear()
        tracks.clear()
    }

    fun invalidate() = map.invalidate()

    /** Centres the map on a point and zooms in (when an SOS row is tapped). */
    fun focus(lat: Double, lon: Double, zoom: Double = 16.0) {
        map.controller.animateTo(GeoPoint(lat, lon))
        map.controller.setZoom(zoom)
    }

    fun addDot(
        lat: Double, lon: Double, title: String,
        docId: String, isSos: Boolean,
        userId: String = "", sinceTimestamp: Long = 0L, type: String = ""
    ) {
        if (docId.isBlank()) return

        val marker = markers.getOrPut(docId) {
            Marker(map).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                map.overlays.add(this)
            }
        }
        marker.position = GeoPoint(lat, lon)
        marker.title = title
        marker.icon = ContextCompat.getDrawable(context, dotDrawableFor(type, isSos))

        // Only an SOS leaves a movement trail worth showing — a fire/crime report is a fixed
        // location, not something to track a live position for.
        if (isSos && userId.isNotBlank()) drawTrack(docId, userId, sinceTimestamp)
    }

    private fun dotDrawableFor(type: String, isSos: Boolean): Int = when {
        isSos -> R.drawable.dot_map_red
        IncidentType.fromRaw(type) == IncidentType.FIRE -> R.drawable.dot_map_orange
        else -> R.drawable.dot_map_gray
    }

    /**
     * Draws the breadcrumb trail the SOS sender has left since pressing SOS, from the per-user
     * location_history LocationService already records independent of SOS state — the SOS pin
     * itself stays fixed at the press point and never moves.
     */
    private fun drawTrack(docId: String, userId: String, sinceTimestamp: Long) {
        val mySeq = (trackRequestSeq[docId] ?: 0) + 1
        trackRequestSeq[docId] = mySeq

        scope.launch {
            try {
                val pts = repository.getLocationTrack(userId, sinceTimestamp).map { (lat, lon) -> GeoPoint(lat, lon) }

                // A newer redraw already superseded this fetch, or the SOS is no longer active
                // (resolved / scrolled out) — drawing now would leave an orphaned line with no
                // incident behind it, so skip it.
                if (trackRequestSeq[docId] != mySeq || !markers.containsKey(docId)) return@launch
                if (pts.size < 2) return@launch

                tracks[docId]?.let { map.overlays.remove(it) }
                val line = Polyline(map).apply {
                    setPoints(pts)
                    outlinePaint.color       = Color.parseColor("#FFAB00")
                    outlinePaint.strokeWidth = 6f
                    outlinePaint.pathEffect  = DashPathEffect(floatArrayOf(12f, 10f), 0f)
                }
                tracks[docId] = line
                map.overlays.add(0, line) // under the SOS pin
                map.invalidate()
            } catch (e: Exception) {
                Log.w("AdminDashboard", "SOS track fetch failed: ${e.message}")
            }
        }
    }
}
