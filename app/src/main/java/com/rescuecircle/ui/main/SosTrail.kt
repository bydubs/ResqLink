package com.rescuecircle.ui.main

import com.rescuecircle.utils.GeoUtils

/**
 * The breadcrumb trail left since SOS was pressed. The SOS pin stays fixed where it was pressed
 * (it does not follow the live position); movement afterwards is recorded here instead, so
 * responders can see where the user has been without the pin jumping around.
 */
class SosTrail(private val minMoveM: Double = 10.0, private val maxStepM: Double = 200.0) {
    private val pts = mutableListOf<Pair<Double, Double>>()
    /** Indexes in [pts] where a new piece begins: a step this long is a jump of the fix, not walking, so no line joins it. */
    private val breaks = mutableSetOf<Int>()

    /** The trail as unbroken pieces, to draw one line each. */
    val segments: List<List<Pair<Double, Double>>> get() =
        pts.indices.groupBy { i -> breaks.count { it <= i } }.values.map { idx -> idx.map { pts[it] } }

    val points: List<Pair<Double, Double>> get() = pts
    /** True once an SOS has been started and not yet cleared. */
    val active: Boolean get() = pts.isNotEmpty()

    /** A fresh SOS: forget any earlier trail and start at the press point. */
    fun start(lat: Double, lon: Double) {
        pts.clear(); breaks.clear()
        pts.add(lat to lon)
    }

    /**
     * Adds a point if the user moved at least [minMoveM] since the last one, and more than the fix's own error ([accuracyM]):
     * a phone standing still on a ±25 m fix jumps by that much from one reading to the next, and drawing those jumps scribbles
     * a tangle of lines. False if ignored.
     */
    fun add(lat: Double, lon: Double, accuracyM: Float = 0f): Boolean {
        val last = pts.lastOrNull() ?: return false
        val moved = GeoUtils.distanceMeters(last.first, last.second, lat, lon)
        if (moved < maxOf(minMoveM, accuracyM.toDouble())) return false
        if (moved > maxStepM) breaks.add(pts.size)
        pts.add(lat to lon)
        return true
    }

    fun clear() { pts.clear(); breaks.clear() }
}

/**
 * Where the user's own pin and its soft circle go. While an SOS is still waiting to upload ([hold]), the pin stays on the spot the
 * SOS was pressed and the circle widens to how far the phone has moved since, so a responder reads "somewhere inside this circle"
 * and not a pin that wanders. Otherwise the pin follows the live fix with its own accuracy as the radius.
 */
object SosHold {
    class Pin(val lat: Double, val lon: Double, val radiusM: Double)

    fun pin(sos: Pair<Double, Double>?, lat: Double, lon: Double, accuracyM: Float, hold: Boolean): Pin =
        if (hold && sos != null)
            Pin(sos.first, sos.second, maxOf(accuracyM.toDouble(), GeoUtils.distanceMeters(sos.first, sos.second, lat, lon)))
        else Pin(lat, lon, accuracyM.toDouble())
}

/** When the user's pin glides to a new fix, and how long it takes. */
object Glide {
    const val DURATION_MS = 500L
    /** A step of a few metres glides, which hides GPS jitter; a first fix or a long jump (a fix that was lost and found) just appears. */
    fun shouldGlide(distanceM: Double): Boolean = distanceM in 0.3..150.0
}

/** How the user's own map pin looks, by where the position came from. */
object MyMarkerStyle {
    class Style(val alpha: Float, val title: String)

    fun of(source: String, accuracyM: Float, displayName: String): Style {
        val acc = accuracyM.toInt()
        return when (source) {
            "GPS+Network" -> Style(1.0f, "You ⭐ GPS+Network (±${acc}m) — $displayName")      // best mode
            "GPS-Offline" -> Style(0.95f, "You 🛰️ GPS Offline (±${acc}m) — $displayName")     // GPS, no internet
            "Network"     -> Style(0.8f, "You 📶 Network (±${acc}m) — $displayName")          // Wi-Fi / cell towers: GPS is off
            else          -> Style(0.6f, "You (±${acc}m) — $displayName")
        }
    }
}

/** Which runtime permissions the home screen needs, as pure rules. */
object PermissionPlan {
    private const val FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    private const val SEND_SMS = "android.permission.SEND_SMS"
    private const val RECEIVE_SMS = "android.permission.RECEIVE_SMS"
    private const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

    const val ANDROID_10 = 29
    const val ANDROID_13 = 33

    /** What the app needs at start: location, SMS send/receive, and notifications on Android 13+. */
    fun required(sdkInt: Int): List<String> = buildList {
        add(FINE_LOCATION); add(SEND_SMS); add(RECEIVE_SMS)
        if (sdkInt >= ANDROID_13) add(POST_NOTIFICATIONS)
    }

    /** The required permissions not yet granted. */
    fun missing(sdkInt: Int, isGranted: (String) -> Boolean): List<String> =
        required(sdkInt).filterNot(isGranted)

    /** Background location is a separate request, from Android 10 on, and only after fine location. */
    fun needsBackgroundLocation(sdkInt: Int, backgroundGranted: Boolean): Boolean =
        sdkInt >= ANDROID_10 && !backgroundGranted
}
