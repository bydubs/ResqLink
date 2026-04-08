package com.rescuecircle.model

/**
 * Represents one member of the family/rescue circle.
 * Stored in Firestore: users/{uid}/circle/{memberId}
 */
data class CircleMember(
    val id: String           = "",
    val name: String         = "",
    val phone: String        = "",
    val latitude: Double     = 0.0,
    val longitude: Double    = 0.0,
    val lastSeen: Long       = 0L,
    val inEmergency: Boolean = false
) {
    fun toMap(): Map<String, Any> = mapOf(
        "id" to id, "name" to name, "phone" to phone,
        "latitude" to latitude, "longitude" to longitude,
        "lastSeen" to lastSeen, "inEmergency" to inEmergency
    )
    companion object {
        fun fromMap(id: String, m: Map<String, Any>) = CircleMember(
            id          = id,
            name        = m["name"]        as? String  ?: "",
            phone       = m["phone"]       as? String  ?: "",
            latitude    = m["latitude"]    as? Double  ?: 0.0,
            longitude   = m["longitude"]   as? Double  ?: 0.0,
            lastSeen    = m["lastSeen"]    as? Long    ?: 0L,
            inEmergency = m["inEmergency"] as? Boolean ?: false
        )
    }
}
