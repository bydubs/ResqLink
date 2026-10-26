package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.model.CommandCenter
import kotlinx.coroutines.tasks.await

/** Where the admin screens read and save command centers. */
interface CommandCenterRepository {
    suspend fun all(): List<CommandCenter>

    /** Registers or updates the center for admin [id] (one per admin). */
    suspend fun save(center: CommandCenter)
}

class FirestoreCommandCenterRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : CommandCenterRepository {
    override suspend fun all(): List<CommandCenter> =
        db.collection(COLLECTION).get().await().documents.mapNotNull { CommandCenter.fromMap(it.id, it.data ?: emptyMap()) }

    override suspend fun save(center: CommandCenter) {
        db.collection(COLLECTION).document(center.id).set(center.toMap(System.currentTimeMillis())).await()
    }

    private companion object { const val COLLECTION = "command_centers" }
}
