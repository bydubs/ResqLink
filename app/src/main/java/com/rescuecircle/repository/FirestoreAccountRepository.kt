package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.rescuecircle.model.AccountInfo
import kotlinx.coroutines.tasks.await

class FirestoreAccountRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : AccountRepository {

    override suspend fun getAccountInfo(uid: String): AccountInfo {
        val admin = db.collection("admins").document(uid).get().await()
        if (admin.exists()) return AccountInfo.admin(approved = admin.getBoolean("approved") == true)

        val user = db.collection("users").document(uid).get().await()
        return AccountInfo.user(hasProfile = user.exists(), hasFullName = user.contains("fullName"))
    }

    override suspend fun saveProfile(uid: String, data: Map<String, Any>) {
        db.collection("users").document(uid).set(data, SetOptions.merge()).await()
    }

    override suspend fun updateProfile(uid: String, data: Map<String, Any>) {
        db.collection("users").document(uid).update(data).await()
    }
}
