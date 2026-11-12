package com.rescuecircle.ui.main

import android.content.Context
import android.graphics.Color
import android.graphics.DashPathEffect
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.rescuecircle.R
import com.rescuecircle.map.MapConfig
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay

/**
 * The user's home map: their own pin, the fixed SOS pin, and the breadcrumb trail since SOS.
 * Where the trail's points come from (and the 10 m rule) is [SosTrail]'s job.
 */
class MainMap(
    private val map: MapView,
    private val scroll: ViewGroup,
    private val context: Context,
    private val displayName: () -> String
) {
    private var myMarker: Marker? = null
    private var sosMarker: Marker? = null
    private var sosTrackLines: List<Polyline> = emptyList()
    private var accuracyCircle: Polygon? = null
    /** Where the current SOS was pressed, or null when none is active. */
    private var sosPoint: Pair<Double, Double>? = null
    private val trail = SosTrail()
    private val firstFix = FirstFix()
    private var rotationOverlay: RotationGestureOverlay? = null

    /** Tiles, gestures and the starting view (last known position, else central Manila). */
    fun setup(lastLat: Double?, lastLon: Double?) {
        map.apply {
            setTileSource(MapConfig.tileSource)
            setMultiTouchControls(true)
            MapConfig.addAttribution(this)
            setBuiltInZoomControls(false)
            controller.setZoom(15.0)

            rotationOverlay = RotationGestureOverlay(this).also { it.isEnabled = true; overlays.add(it) }

            // Fix snappy/stolen touch — disallow the ScrollView from intercepting map gestures
            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        scroll.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        scroll.requestDisallowInterceptTouchEvent(false)
                }
                v.onTouchEvent(event)
            }
        }
        val center = if (lastLat != null && lastLon != null) GeoPoint(lastLat, lastLon) else GeoPoint(14.5995, 120.9842)
        map.controller.setCenter(center)
        if (lastLat != null && lastLon != null) showMe(lastLat, lastLon)
    }

    /** Puts (or moves) the user's own pin. */
    fun showMe(lat: Double, lon: Double) {
        val marker = myMarker ?: Marker(map).apply {
            title = "You — ${displayName()}"
            icon = ContextCompat.getDrawable(context, R.drawable.dot_map_me)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            map.overlays.add(this)
        }.also { myMarker = it }
        marker.position = GeoPoint(lat, lon)
        map.invalidate()
    }

    /** The soft circle around the pin: as wide as the fix can be off, so a rough position looks rough and a good one tight. */
    private fun showAccuracy(lat: Double, lon: Double, accuracyM: Float) {
        val circle = accuracyCircle ?: Polygon(map).apply {
            fillPaint.color = Color.parseColor("#331A73E8")
            outlinePaint.color = Color.parseColor("#661A73E8")
            outlinePaint.strokeWidth = 2f
            setOnClickListener { _, _, _ -> false }   // not a tap target: the pin stays the one to tap
            map.overlays.add(0, this)   // under the pin and the trail
        }.also { accuracyCircle = it }
        circle.points = Polygon.pointsAsCircle(GeoPoint(lat, lon), accuracyM.toDouble().coerceIn(MIN_CIRCLE_M, MAX_CIRCLE_M))
    }

    /** A new position from the location service: move the pin, style it by source, and extend the SOS trail. */
    fun onPosition(lat: Double, lon: Double, accuracyM: Float, source: String, holdAtSos: Boolean = false) {
        // [holdAtSos]: the SOS has not reached the server, so the pin stays where it was pressed and only the circle grows
        val pin = SosHold.pin(sosPoint, lat, lon, accuracyM, holdAtSos)
        showMe(pin.lat, pin.lon)
        showAccuracy(pin.lat, pin.lon, pin.radiusM.toFloat())
        // Bring the map to the user once, on the first real position (see FirstFix)
        if (firstFix.shouldCenter(lat, lon)) map.controller.animateTo(GeoPoint(lat, lon))
        // The SOS pin stays put where it was pressed — don't follow the live position.
        // Record movement since then as a breadcrumb trail instead.
        if (sosMarker != null && trail.add(lat, lon, accuracyM)) redrawTrail()
        myMarker?.apply {
            val style = MyMarkerStyle.of(source, accuracyM, displayName())
            alpha = style.alpha
            title = style.title
        }
        map.invalidate()
    }

    /** Places the SOS pin at the exact point SOS was pressed. Called once, at press time. */
    fun showSos(lat: Double, lon: Double) {
        val pt = GeoPoint(lat, lon)

        // Fresh SOS — clear any leftover trail from a previous one.
        sosTrackLines.forEach { map.overlays.remove(it) }
        sosTrackLines = emptyList()
        trail.start(lat, lon)
        sosPoint = lat to lon

        val marker = sosMarker ?: Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            map.overlays.add(this)
        }.also { sosMarker = it }
        marker.position = pt
        marker.title = "🚨 SOS Sent — ${displayName()}"
        marker.icon = ContextCompat.getDrawable(context, R.drawable.ic_sos_marker)

        // Zoom map to SOS location
        map.controller.animateTo(pt)
        map.controller.setZoom(17.0)
        map.invalidate()
    }

    private fun redrawTrail() {
        sosTrackLines.forEach { map.overlays.remove(it) }
        // One line per unbroken piece, so a jump of the fix is a gap, not a straight line across the map
        sosTrackLines = trail.segments.filter { it.size > 1 }.map { piece ->
            Polyline(map).apply {
                setPoints(piece.map { GeoPoint(it.first, it.second) })
                outlinePaint.color       = Color.parseColor("#FFAB00")
                outlinePaint.strokeWidth = 6f
                outlinePaint.pathEffect  = DashPathEffect(floatArrayOf(12f, 10f), 0f)
                // Under the SOS pin/marker overlays so the pin stays on top.
                map.overlays.add(0, this)
            }
        }
    }

    /** Clears the fixed SOS pin and its breadcrumb trail once the emergency is resolved. */
    fun clearSos() {
        sosPoint = null
        sosMarker?.let { map.overlays.remove(it) }
        sosMarker = null
        sosTrackLines.forEach { map.overlays.remove(it) }
        sosTrackLines = emptyList()
        trail.clear()
        map.invalidate()
    }

    fun focusOn(lat: Double, lon: Double) = map.controller.animateTo(GeoPoint(lat, lon))

    /** Brings the map back to ([lat], [lon]) at street zoom, wherever it was panned or zoomed to. */
    fun recenter(lat: Double, lon: Double) { map.controller.animateTo(GeoPoint(lat, lon), 17.0, 600L) }

    private companion object {
        /** Even a precise fix gets a visible ring; a hopeless one is not drawn wider than a city block cluster. */
        const val MIN_CIRCLE_M = 5.0
        const val MAX_CIRCLE_M = 1_000.0
    }
}
