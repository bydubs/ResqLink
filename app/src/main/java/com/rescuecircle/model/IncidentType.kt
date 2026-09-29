package com.rescuecircle.model

/**
 * Canonical incident types offered in ReportIncidentActivity, backed by the same lowercase
 * raw strings already stored in Firestore's `reports.type` field.
 *
 * Previously these were scattered string literals repeated across ReportIncidentActivity
 * (writing them), AdminReportsActivity (filtering by them), and AdminDashboardActivity
 * (color-coding by them) — a typo in any one of those (e.g. "Fire" vs "fire") would silently
 * fail to match instead of erroring. Centralized here so there's exactly one place that
 * defines what a valid incident type is.
 */
enum class IncidentType(val raw: String, val displayName: String, val emoji: String) {
    FIRE("fire", "Fire", "🔥"),
    CRIME("crime", "Crime", "🔫"),
    MEDICAL("medical", "Medical", "🏥"),
    FLOOD("flood", "Flood", "🌊"),
    ACCIDENT("accident", "Road Accident", "🚗"),
    OTHER("other", "Other", "⚠️");

    /** Label for the report-form buttons, e.g. "🔥 Fire". */
    val buttonLabel: String get() = "$emoji $displayName"

    companion object {
        /** Falls back to OTHER for an unknown or blank raw value instead of throwing. */
        fun fromRaw(raw: String?): IncidentType =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: OTHER

        /** Display text for a stored raw type; "Incident" when the report has no type at all. */
        fun displayNameOf(raw: String?): String =
            if (raw.isNullOrBlank()) "Incident" else fromRaw(raw).displayName
    }
}
