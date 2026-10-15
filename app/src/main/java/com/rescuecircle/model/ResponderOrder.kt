package com.rescuecircle.model

/**
 * Orders a list of incidents for a responder standing at a point: open ones nearest first, then
 * finished ones (acknowledged or completed) in the order they were given, since there is nothing
 * left to reach for them. Used by the Tracking and Reports screens; the dashboard has its own
 * ranking because it can also use road ETAs.
 */
object ResponderOrder {

    /**
     * [items] reordered for a responder at ([lat], [lon]). [report] says which [Report] an item
     * stands for. The open item whose id is [pinnedId], if any, stays first — an incident the admin
     * opened on purpose shouldn't slide down the list. Distance is straight-line; an incident with
     * no location sorts after those with one, and ties keep the newest first.
     */
    fun <T> nearestFirst(
        items: List<T>, lat: Double, lon: Double,
        pinnedId: String? = null,
        report: (T) -> Report
    ): List<T> {
        val (open, finished) = items.partition { !report(it).statusOrPending.isResolved }
        val pinned = pinnedId?.let { id -> open.firstOrNull { report(it).id == id } }
        val ranked = open.filter { it !== pinned }.sortedWith(
            compareBy<T> { report(it).distanceFromM(lat, lon) ?: Double.MAX_VALUE }
                .thenByDescending { report(it).timestamp }
        )
        return listOfNotNull(pinned) + ranked + finished
    }
}
