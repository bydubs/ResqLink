package com.rescuecircle.model

/**
 * What the admin dashboard shows: the three counters and the top "requesting help" incidents.
 * Computed from plain [Report]s so the counting rules can be unit-tested without Firestore.
 */
data class DashboardSummary(
    val immediate: Int,
    val responding: Int,
    val completed: Int,
    /** SOS requests first (more urgent), then active reports, capped at [from]'s `maxIncidents`. */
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
         */
        fun from(sos: List<Report>, reports: List<Report>, maxIncidents: Int = 4): DashboardSummary {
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
            return DashboardSummary(immediate, responding, completed, (activeSos + activeReports).take(maxIncidents))
        }
    }
}
