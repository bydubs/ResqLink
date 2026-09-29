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
        /** Uses the most recent request that isn't completed; anything but pending/responding is all clear. */
        fun from(requests: List<Report>): SosStatus {
            val latest = requests
                .filter { it.status != ReportStatus.COMPLETED }
                .maxByOrNull { it.timestamp }
            return when (latest?.status) {
                ReportStatus.RESPONDING -> Responding(
                    responderName = latest.responderName ?: "Responder",
                    responderLat  = latest.responderLat,
                    responderLon  = latest.responderLon
                )
                ReportStatus.PENDING -> Pending
                else -> AllClear
            }
        }
    }
}
