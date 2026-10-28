package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.model.CommandCenter
import kotlinx.coroutines.tasks.await

/** Where the admin screens read and save command centers. */
interface CommandCenterRepository {
    suspend fun all(): List<CommandCenter>

    /** Registers or updates the center for admin [id] (one per admin). */
    suspend fun save(center: CommandCenter)

    /** Removes the center of admin [id] (when the Command Center clears that admin's barangay). */
    suspend fun remove(id: String)
}

class FirestoreCommandCenterRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : CommandCenterRepository {
    override suspend fun all(): List<CommandCenter> =
        db.collection(COLLECTION).get().await().documents.mapNotNull { CommandCenter.fromMap(it.id, it.data ?: emptyMap()) }

    override suspend fun save(center: CommandCenter) {
        db.collection(COLLECTION).document(center.id).set(center.toMap(System.currentTimeMillis())).await()
    }

    override suspend fun remove(id: String) {
        db.collection(COLLECTION).document(id).delete().await()
    }

    private companion object { const val COLLECTION = "barangay_stations" }
}
