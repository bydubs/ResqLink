package com.rescuecircle.repository

import com.rescuecircle.model.LocationUpdate

/** Where a user's phone publishes its position for responders to see. */
interface LocationRepository {
    /** Overwrites the user's current position (the pin an admin sees). */
    suspend fun saveLiveLocation(update: LocationUpdate)

    /** Appends a point to the user's location trail. */
    suspend fun appendHistory(update: LocationUpdate)
}
