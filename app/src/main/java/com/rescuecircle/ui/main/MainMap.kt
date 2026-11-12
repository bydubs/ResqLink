package com.rescuecircle.ui.main

import android.content.Context
import android.graphics.Color
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.rescuecircle.R
import com.rescuecircle.map.MapConfig
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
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
    private var beam: BeamMarker? = null
    /** Where the dot and circle are drawn now, and the circle's radius; the glide starts from here. */
    private var shown: GeoPoint? = null
    private var shownRadiusM = 0.0
    private var glide: ValueAnimator? = null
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
        beam?.position = marker.position
        map.invalidate()
    }

    /** The way the phone faces, degrees clockwise from true north, or null when there is no compass: the beam shows only with one. */
    fun setFacing(deg: Float?) {
        val b = beam ?: BeamMarker(map).apply {
            icon = ContextCompat.getDrawable(context, R.drawable.dot_map_beam)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
            setOnMarkerClickListener { _, _ -> false }
            // Under the dot, over the circle: the circle sits at index 0
            map.overlays.add(minOf(1, map.overlays.size), this)
        }.also { beam = it }
        if (b.facing == deg) return
        b.facing = deg
        b.setVisible(deg != null)
        myMarker?.position?.let { b.position = it }
        map.invalidate()
    }

    /** Moves the dot, its circle and the beam to [lat],[lon] and [radiusM], gliding there unless it is a first fix or a long jump. */
    private fun moveTo(lat: Double, lon: Double, radiusM: Double) {
        val from = shown
        val fromRadius = shownRadiusM
        glide?.cancel()
        if (from == null || !Glide.shouldGlide(from.distanceToAsDouble(GeoPoint(lat, lon)))) {
            showMe(lat, lon); showAccuracy(lat, lon, radiusM.toFloat())
            shown = GeoPoint(lat, lon); shownRadiusM = radiusM
            return
        }
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Glide.DURATION_MS
            addUpdateListener {
                val k = it.animatedFraction
                val la = from.latitude + (lat - from.latitude) * k
                val lo = from.longitude + (lon - from.longitude) * k
                val r = fromRadius + (radiusM - fromRadius) * k
                showMe(la, lo); showAccuracy(la, lo, r.toFloat())
                shown = GeoPoint(la, lo); shownRadiusM = r
            }
            start()
        }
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
        moveTo(pin.lat, pin.lon, pin.radiusM)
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

    /** The beam: turns against the map's rotation so it points the way the phone faces even when the map is twisted. */
    private class BeamMarker(map: MapView) : Marker(map) {
        var facing: Float? = null
        override fun draw(canvas: Canvas, pj: Projection) {
            val f = facing ?: return
            rotation = -pj.orientation - f
            super.draw(canvas, pj)
        }
    }

    private companion object {
        /** Even a precise fix gets a visible ring; a hopeless one is not drawn wider than a city block cluster. */
        const val MIN_CIRCLE_M = 5.0
        const val MAX_CIRCLE_M = 1_000.0
    }
}
