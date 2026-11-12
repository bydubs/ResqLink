package com.rescuecircle.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * Everything AdminNavigationActivity needs to start guiding a responder to an incident.
 *
 * Previously passed as ~9 separate Intent extras (destLat, destLon, adminLat, adminLon, a
 * routePoints DoubleArray flattened by hand, distanceM, durationSec, docId, isSos, userId,
 * isEmergencyDirect) that AdminTrackingActivity had to put and AdminNavigationActivity had to
 * get back out in the exact same order/keys/types — easy to typo a key or forget a field when
 * either side changes, with no compiler check catching it. One Parcelable makes the handoff a
 * single typed value instead of a bag of untyped key-value pairs.
 */
@Parcelize
data class NavigationRequest(
    val destLat: Double,
    val destLon: Double,
    val adminLat: Double,
    val adminLon: Double,
    val routePoints: List<Pair<Double, Double>>,
    val distanceM: Double,
    val durationSec: Double,
    val docId: String,
    val isSos: Boolean,
    /** The reporter's uid, so Navigation can keep following their live location. */
    val userId: String,
    /**
     * Emergency route = direct line, not a road route — Navigation must not try to follow it
     * as one (no road-based reroute/off-route logic applies).
     */
    val isEmergencyDirect: Boolean,
    /** When the incident was filed; the reporter's live positions older than this are ignored. */
    val sinceMs: Long = 0L,
    /** The phone number of an SOS that came in by text, and the names for its reply texts; null when there is nobody to text. */
    val replyNumber: String? = null,
    val senderName: String? = null,
    val responderFirst: String? = null
) : Parcelable {
    companion object {
        const val EXTRA_KEY = "navigation_request"
    }
}
