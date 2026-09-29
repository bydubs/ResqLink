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
    val userName: String
) {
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
                userName  = data["userName"] as? String ?: "User"
            )
        }
    }
}
