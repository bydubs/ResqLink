package com.rescuecircle.model

import com.rescuecircle.utils.GeoUtils

/**
 * A command center (station) an approved admin has registered from Settings, stored in
 * `barangay_stations/{adminUid}`. Admins who register the same [name] are that center's responders.
 */
data class CommandCenter(
    val id: String,
    val name: String,
    /** Admin department: Fire, Crime, Disaster, Accident, Medical or LGU. */
    val department: String,
    val latitude: Double,
    val longitude: Double,
    val adminName: String? = null
) {
    /** Exactly the fields `firestore.rules` allow for a command center, and nothing else. */
    fun toMap(now: Long): Map<String, Any> = buildMap {
        put("name", name); put("department", department)
        put("latitude", latitude); put("longitude", longitude)
        adminName?.let { put("adminName", it) }
        put("updatedAt", now)
    }

    companion object {
        fun fromMap(id: String, d: Map<String, Any?>): CommandCenter? {
            val name = (d["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val lat = (d["latitude"] as? Number)?.toDouble() ?: return null
            val lon = (d["longitude"] as? Number)?.toDouble() ?: return null
            return CommandCenter(id, name, d["department"] as? String ?: "", lat, lon, d["adminName"] as? String)
        }
    }
}

/** The command center closest to an incident, and who answers for it. */
data class NearestCenter(
    val name: String,
    val department: String,
    val distanceM: Double,
    val responders: List<String>
) {
    /** "Fire Station 1 · 1.2 km" */
    val label: String get() = "$name · " +
        if (distanceM < 1000) "${distanceM.toInt()} m" else String.format(java.util.Locale.US, "%.1f km", distanceM / 1000)
}

object CommandCenters {
    /** The name a barangay's command center is registered under. */
    fun barangayCenterName(barangay: String) = "Brgy. $barangay"

    /** The department that handles an incident type; null (any department) when it has no clear owner. */
    fun departmentFor(type: IncidentType?): String? = when (type) {
        IncidentType.FIRE -> "Fire"
        IncidentType.CRIME -> "Crime"
        IncidentType.MEDICAL -> "Medical"
        IncidentType.FLOOD -> "Disaster"
        IncidentType.ACCIDENT -> "Accident"
        IncidentType.OTHER, null -> null
    }

    /**
     * The center of the barangay [report] falls in, if one is registered; otherwise the closest center
     * (straight-line), preferring ones of the department that
     * handles its type and falling back to any center when none match. Null when the report has
     * no location or there are no centers.
     */
    fun nearest(centers: List<CommandCenter>, report: Report, barangays: List<AreaBorder> = emptyList()): NearestCenter? {
        val lat = report.latitude; val lon = report.longitude
        if (!report.hasLocation || lat == null || lon == null) return null
        val dept = departmentFor(report.type)
        // The barangay the incident is in answers first; only when nobody registered for it does distance decide.
        val own = Areas.barangayOf(barangays, report)?.takeIf { it != Areas.OUTSIDE }
            ?.let { b -> centers.filter { it.name.equals(barangayCenterName(b), ignoreCase = true) } }.orEmpty()
        val pool = own.ifEmpty {
            centers.filter { dept != null && it.department.equals(dept, ignoreCase = true) }.ifEmpty { centers }
        }
        val best = pool.minByOrNull { GeoUtils.distanceMeters(lat, lon, it.latitude, it.longitude) } ?: return null
        val same = pool.filter { it.name.equals(best.name, ignoreCase = true) }
        return NearestCenter(
            name = best.name, department = best.department,
            distanceM = GeoUtils.distanceMeters(lat, lon, best.latitude, best.longitude),
            responders = same.map { it.adminName?.takeIf(String::isNotBlank) ?: "Responder" }.distinct()
        )
    }
}
