package com.rescuecircle.model

/**
 * A user's live position from Firestore's `live_locations/{uid}` document, as shown on the
 * admin Tracking map. Pure parsing so the defaults can be unit-tested.
 */
data class LiveLocation(
    val latitude: Double,
    val longitude: Double,
    /** Horizontal accuracy in metres; [UNKNOWN_ACCURACY] when the document has none. */
    val accuracy: Double,
    val userName: String,
    /** When the phone took this fix (0 when the document has none). */
    val timestamp: Long = 0L
) {
    /**
     * False for a position older than [sinceMs]: a phone that went offline stops updating this document, so its
     * position can predate the SOS and must not replace the location the SOS was sent from.
     */
    fun notOlderThan(sinceMs: Long) = timestamp == 0L || timestamp >= sinceMs

    companion object {
        const val UNKNOWN_ACCURACY = 999.0

        /** Returns null when the document has no usable latitude/longitude. */
        fun fromMap(data: Map<String, Any?>): LiveLocation? {
            val lat = (data["latitude"] as? Number)?.toDouble() ?: return null
            val lon = (data["longitude"] as? Number)?.toDouble() ?: return null
            return LiveLocation(
                latitude  = lat,
                longitude = lon,
                accuracy  = (data["accuracy"] as? Number)?.toDouble() ?: UNKNOWN_ACCURACY,
                userName  = data["userName"] as? String ?: "User",
                timestamp = (data["timestamp"] as? Number)?.toLong() ?: 0L
            )
        }
    }
}
