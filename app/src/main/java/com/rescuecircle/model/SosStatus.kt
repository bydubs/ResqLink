package com.rescuecircle.model

/**
 * What the user's own SOS requests currently mean for their home screen. Derived from the
 * requests in one place so the "which request counts" rule can be unit-tested.
 */
sealed class SosStatus {
    /** No open request: everything completed, acknowledged, or there was never one. */
    object AllClear : SosStatus()

    /** The latest open request is still waiting for a responder. */
    object Pending : SosStatus()

    /** A responder is on the way; position is null until they report one. */
    data class Responding(
        val responderName: String,
        val responderLat: Double?,
        val responderLon: Double?
    ) : SosStatus() {
        val hasPosition: Boolean get() = responderLat != null && responderLon != null
    }

    companion object {
        /**
         * Uses the most recent request that isn't completed (one with a responder on the way first); anything but pending/responding is all
         * clear. With [nowMs], a request nobody picked up within [Report.EXPIRY_MS] is ignored, as
         * the admin screens ignore it: the admin can no longer see it to close it, so it must not
         * keep this screen red forever.
         */
        fun from(requests: List<Report>, nowMs: Long? = null): SosStatus {
            val open = requests
                .filter { it.status != ReportStatus.COMPLETED }
                .filter { nowMs == null || !it.isExpired(nowMs) }
            // A responder already on the way for one of the sender's requests counts for all of them
            val latest = open.filter { it.status == ReportStatus.RESPONDING }.maxByOrNull { it.timestamp }
                ?: open.maxByOrNull { it.timestamp }
            return when (latest?.status) {
                ReportStatus.RESPONDING -> Responding(
                    responderName = latest.responderName?.takeIf { it.isNotBlank() } ?: "Responder",
                    responderLat  = latest.responderLat,
                    responderLon  = latest.responderLon
                )
                ReportStatus.PENDING -> Pending
                else -> AllClear
            }
        }
    }
}
