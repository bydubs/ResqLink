package com.rescuecircle.model

import kotlin.math.abs

/** How close (m) the late SOS and its SMS copy must be: the text carries the same position, rounded. */
private const val MAX_DISTANCE_M = 25.0
/** The copy is stamped with the receiving phone's clock, so it may look this much earlier than the press. */
private const val SKEW_MS = 30_000L
/** A text can wait for a signal; past this it is another SOS. shortcut: no "queued" flag on the original (the rules whitelist its fields), so a window; add the flag if a text waits longer. */
private const val MAX_DELAY_MS = 10 * 60_000L

/**
 * What a late SOS takes from its SMS copy [twin] when it arrives: a finished status, or "responding" with the responder
 * (so the sender's banner shows "Incoming Responder"). Null while the copy is still waiting, so there is nothing to take.
 */
internal fun lateSosCatchUp(twin: Report): Map<String, Any>? = when (twin.statusOrPending) {
    ReportStatus.ACKNOWLEDGED, ReportStatus.COMPLETED -> mapOf("status" to twin.statusOrPending.raw)
    ReportStatus.RESPONDING -> buildMap {
        put("status", ReportStatus.RESPONDING.raw)
        put("responderName", twin.responderName?.takeIf { it.isNotBlank() } ?: "Responder")
        twin.responderLat?.let { put("responderLat", it) }
        twin.responderLon?.let { put("responderLon", it) }
    }
    else -> null
}

/**
 * What to write to a late [sos] given its [twin]: the twin's catch-up, but nothing when the late SOS is already responding and the
 * twin still is (it would be the same write every time), so only a finish (or a first response) reaches it.
 */
internal fun lateSosUpdate(sos: Report, twin: Report): Map<String, Any>? =
    lateSosCatchUp(twin)?.takeUnless { sos.statusOrPending == ReportStatus.RESPONDING && it["status"] == ReportStatus.RESPONDING.raw }

/**
 * An SOS pressed with no internet is texted (an admin phone saves that text as an SMS-source copy, which then gets handled)
 * and also queued, so it reaches the server later as a second, pending request. This finds the copy a late [sos] belongs to
 * among [candidates] (SMS-source SOS under the same name): the closest in time within [MAX_DISTANCE_M] and the delay above, or
 * null. The closest one, so a second SOS pressed soon after the first pairs with its own text, not the first one's.
 */
internal fun lateSosTwin(sos: Report, candidates: List<Report>): Report? {
    if (!sos.hasLocation) return null
    return candidates
        .filter { it.source == SosSource.SMS.raw && it.id != sos.id }
        .filter { (it.distanceFromM(sos.latitude!!, sos.longitude!!) ?: Double.MAX_VALUE) <= MAX_DISTANCE_M }
        .filter { it.timestamp - sos.timestamp in -SKEW_MS..MAX_DELAY_MS }
        .minByOrNull { abs(it.timestamp - sos.timestamp) }
}
