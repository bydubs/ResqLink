package com.rescuecircle.model

/**
 * What the admin dashboard shows: the three counters and the top "requesting help" incidents.
 * Computed from plain [Report]s so the counting rules can be unit-tested without Firestore.
 */
data class DashboardSummary(
    val immediate: Int,
    val responding: Int,
    val completed: Int,
    /**
     * Active incidents, nearest to the responder first when their position is known (otherwise
     * SOS first, then reports), capped at [from]'s `maxIncidents`.
     */
    val incidents: List<Report>
) {
    val activeCount: Int get() = immediate + responding

    companion object {
        /**
         * @param sos all SOS requests, newest first
         * @param reports all incident reports, newest first
         *
         * Immediate = pending SOS + pending/immediate reports; Responding = responding in either;
         * Completed = completed in either. Documents with no recognized status aren't counted.
         * Unattended requests older than [Report.EXPIRY_MS] are dropped before anything is counted.
         *
         * With a responder position, incidents are ordered quickest-to-reach first (see
         * [nearestFirst]); ones with no location go last, and ties keep the newest first.
         */
        fun from(
            allSos: List<Report>,
            allReports: List<Report>,
            maxIncidents: Int = 4,
            now: Long = System.currentTimeMillis(),
            responderLat: Double? = null,
            responderLon: Double? = null,
            etaSecByKey: Map<String, Double> = emptyMap()
        ): DashboardSummary {
            val sos = allSos.filterNot { it.isExpired(now) }.latestOpenPerSender()
            val reports = allReports.filterNot { it.isExpired(now) }.latestOpenPerSender()
            var immediate = 0
            var responding = 0
            var completed = 0

            for (r in sos) when (r.status) {
                ReportStatus.PENDING    -> immediate++
                ReportStatus.RESPONDING -> responding++
                ReportStatus.COMPLETED  -> completed++
                else -> {}
            }
            for (r in reports) when (r.status) {
                ReportStatus.RESPONDING -> responding++
                ReportStatus.COMPLETED  -> completed++
                ReportStatus.IMMEDIATE, ReportStatus.PENDING -> immediate++
                else -> {}
            }

            val activeSos = sos.filter { it.status == ReportStatus.PENDING || it.status == ReportStatus.RESPONDING }
            val activeReports = reports.filter { it.status != null && it.status != ReportStatus.COMPLETED }
            val active = activeSos + activeReports
            val ordered = if (responderLat != null && responderLon != null)
                nearestFirst(active, responderLat, responderLon, etaSecByKey)
            else active
            return DashboardSummary(immediate, responding, completed, ordered.take(maxIncidents))
        }

        /** Assumed average road speed (~30 km/h) to turn a straight-line distance into a time. */
        const val FALLBACK_SPEED_M_PER_SEC = 8.3

        /**
         * [incidents] quickest to reach first. An incident's time is its road ETA from
         * [etaSecByKey] (keyed by [Report.key]) when known, otherwise its straight-line distance at
         * [FALLBACK_SPEED_M_PER_SEC]. No location sorts last; ties keep the newest first.
         */
        fun nearestFirst(
            incidents: List<Report>, lat: Double, lon: Double,
            etaSecByKey: Map<String, Double> = emptyMap()
        ): List<Report> = incidents.sortedWith(
            compareBy<Report> { r ->
                etaSecByKey[r.key]
                    ?: r.distanceFromM(lat, lon)?.let { it / FALLBACK_SPEED_M_PER_SEC }
                    ?: Double.MAX_VALUE
            }.thenByDescending { it.timestamp }
        )
    }
}
