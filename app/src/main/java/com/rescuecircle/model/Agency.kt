package com.rescuecircle.model

/**
 * The responding agencies an admin can belong to and a report can be sent to. The admin's department
 * pick stores [department] ("Fire"); the report form stores the short [code] ("BFP"), so either one
 * names the agency. [blurb] says what the agency does, and [types] are the incidents it deals with.
 */
enum class Agency(val department: String, val code: String, val blurb: String, val types: Set<IncidentType>) {
    FIRE("Fire", "BFP", "Fire and Rescue Operation", setOf(IncidentType.FIRE)),
    LGU("LGU", "LGU", "Local Government Unit", emptySet()),
    MEDICAL("Medical", "DOH", "Medical Services", setOf(IncidentType.MEDICAL)),
    DISASTER("Disaster", "MDRRMO", "Disaster Response Coordination", setOf(IncidentType.FLOOD)),
    CRIME("Crime", "PNP", "Law Enforcement and Safety", setOf(IncidentType.CRIME)),
    ACCIDENT("Accident", "Accident", "Humanitarian and First Aid Response", setOf(IncidentType.ACCIDENT));

    /** Whether [name], a stored department or responder, is this agency (by its name or its short code). */
    private fun named(name: String?): Boolean =
        name != null && (department.equals(name, ignoreCase = true) || code.equals(name, ignoreCase = true))

    /**
     * Whether [report] belongs under this agency in a list: it is one of the incidents the agency deals
     * with, whoever else was sent to it (a fire the police were also called to is still a fire). An
     * agency with no incident type of its own, like LGU, matches reports sent to it by name.
     */
    fun handles(report: Report): Boolean =
        if (types.isNotEmpty()) report.type in types
        else named(report.department) || report.responders.any { named(it) }

    /**
     * Whether an admin of this agency sees [report]: the incidents it deals with, and any report that was
     * sent to it by name (a fire the police were also called to still reaches the police).
     */
    fun covers(report: Report): Boolean =
        report.label?.let { named(it) }   // the verifier's label decides, whatever the type was
            ?: (handles(report) || named(report.department) || report.responders.any { named(it) })

    companion object {
        /** The tag for a stored department or responder ("Fire" and "BFP" both show as "BFP"); an unknown one shows as it is, none as "—". */
        fun codeOf(department: String?): String =
            entries.firstOrNull { it.named(department) }?.code
                ?: department?.takeIf { it.isNotBlank() } ?: "—"
    }
}
