package com.rescuecircle.model

/**
 * One position report from a user's phone, written both as their current position
 * (`live_locations/{uid}`) and as a history point (`location_history/{uid}/points`).
 */
data class LocationUpdate(
    val userId: String,
    val userName: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double,
    val address: String,
    val timestamp: Long
) {
    /** Exactly the fields `firestore.rules` allow for a location write. */
    fun toMap(): Map<String, Any> = mapOf(
        "userId"    to userId,
        "userName"  to userName,
        "latitude"  to latitude,
        "longitude" to longitude,
        "accuracy"  to accuracy,
        "address"   to address,
        "timestamp" to timestamp
    )
}
