package com.rescuecircle.model

/**
 * What the Command Center's Monitor shows, worked out in one place from the plain requests so the tiles, the
 * list, its heading and the bell can never disagree. A sender with several open requests of one kind counts and
 * lists once (see [latestOpenPerSender]).
 *
 * @param startOfToday the tiles count today's requests, as their "Today" caption says
 */
class CommandCenterSummary(sos: List<Report>, reports: List<Report>, startOfToday: Long) {
    private val sosRows = sos.latestOpenPerSender()
    private val reportRows = reports.latestOpenPerSender()
    private val today = (sosRows + reportRows).filter { it.timestamp >= startOfToday }

    val urgent: Int = today.count { it.statusOrPending == ReportStatus.PENDING || it.statusOrPending == ReportStatus.IMMEDIATE }
    val active: Int = today.count { it.statusOrPending != ReportStatus.COMPLETED }
    /** Open and handed to an admin or sent to barangays. */
    val assigned: Int = today.count { it.statusOrPending != ReportStatus.COMPLETED && it.isRouted }
    val closed: Int = today.count { it.statusOrPending == ReportStatus.COMPLETED }

    private fun open(list: List<Report>) = list.filter { it.statusOrPending != ReportStatus.COMPLETED }

    /** Open requests of one kind: those nobody has been given yet first, then those already handed on, newest first. */
    fun openList(sos: Boolean): List<Report> =
        open(if (sos) sosRows else reportRows).sortedWith(compareBy<Report> { it.isRouted }.thenByDescending { it.timestamp })

    /** Every request nobody has been given yet, of either kind, newest first: what the bell lists. */
    val unassigned: List<Report> =
        (open(sosRows) + open(reportRows)).filter { !it.isRouted }.sortedByDescending { it.timestamp }

    /** The bell's dot: something is waiting for the Command Center. */
    val hasUnassigned: Boolean get() = unassigned.isNotEmpty()

    /** The line above the list, e.g. "2 unassigned requests" or "3 open requests · 1 unassigned". */
    fun heading(sos: Boolean): String {
        val open = openList(sos)
        val waiting = open.count { !it.isRouted }
        return when {
            waiting == open.size -> if (open.size == 1) "1 unassigned request" else "${open.size} unassigned requests"
            else -> "${open.size} open request${if (open.size == 1) "" else "s"} · $waiting unassigned"
        }
    }
}
