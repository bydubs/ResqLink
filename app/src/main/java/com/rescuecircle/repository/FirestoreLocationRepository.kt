package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.model.LocationUpdate
import kotlinx.coroutines.tasks.await

class FirestoreLocationRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : LocationRepository {

    override suspend fun saveLiveLocation(update: LocationUpdate) {
        db.collection("live_locations").document(update.userId).set(update.toMap()).await()
    }

    override suspend fun appendHistory(update: LocationUpdate) {
        db.collection("location_history").document(update.userId).collection("points")
            .add(update.toMap()).await()
    }
}
