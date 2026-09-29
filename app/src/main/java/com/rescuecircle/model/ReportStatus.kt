package com.rescuecircle.model

/**
 * Lifecycle status of a report or SOS request, backed by the same lowercase raw strings already
 * stored in Firestore's `status` field (both `reports` and `sos_requests`).
 *
 * Previously "pending" / "responding" / "immediate" / "completed" were string literals repeated
 * across the dashboard counters, the reports list, tracking, navigation and the user's home
 * screen, so a typo in any one of them would silently stop matching. Centralized here, the same
 * way [IncidentType] centralizes incident types.
 */
enum class ReportStatus(val raw: String, val displayName: String) {
    PENDING("pending", "Pending"),
    IMMEDIATE("immediate", "Immediate"),
    RESPONDING("responding", "Responding"),
    ACKNOWLEDGED("acknowledged", "Acknowledged"),
    COMPLETED("completed", "Completed");

    /** Still needs (or is getting) a response: not yet acknowledged or completed. */
    val isActive: Boolean get() = this == PENDING || this == IMMEDIATE || this == RESPONDING

    /** The incident is over from the responder's point of view. */
    val isResolved: Boolean get() = this == ACKNOWLEDGED || this == COMPLETED

    companion object {
        /** Statuses to query when listing "active" reports (each is a separate Firestore query). */
        val activeStatuses: List<ReportStatus> get() = entries.filter { it.isActive }

        /**
         * Returns null for a missing or unrecognized value instead of guessing, so callers that
         * treat "no status" differently from "pending" (e.g. the dashboard counters) can. Callers
         * that want the old `?: "pending"` default write `fromRaw(x) ?: PENDING`.
         */
        fun fromRaw(raw: String?): ReportStatus? =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) }
    }
}
