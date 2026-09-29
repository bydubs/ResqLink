package com.rescuecircle.model

/**
 * The filter chips on the admin Reports screen. Replaces the raw "all"/"active"/"completed"/
 * "sos"/"fire"/"crime" strings that used to be compared in several places.
 *
 * [matches] states what each filter means in plain code so it can be unit-tested and reused by
 * fakes; the Firestore repository implements the same meaning as queries.
 */
enum class ReportFilter {
    ALL, ACTIVE, COMPLETED, FIRE, CRIME, SOS;

    fun matches(report: Report): Boolean = when (this) {
        SOS       -> report.isSos
        ALL       -> !report.isSos
        ACTIVE    -> !report.isSos && report.status?.isActive == true
        COMPLETED -> !report.isSos && report.status == ReportStatus.COMPLETED
        FIRE      -> !report.isSos && report.type == IncidentType.FIRE
        CRIME     -> !report.isSos && report.type == IncidentType.CRIME
    }
}
