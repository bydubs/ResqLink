package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.rescuecircle.model.AccountInfo
import com.rescuecircle.model.AdminSummary
import kotlinx.coroutines.tasks.await

class FirestoreAccountRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : AccountRepository {

    override suspend fun getAccountInfo(uid: String): AccountInfo {
        val admin = db.collection("admins").document(uid).get().await()
        if (admin.exists()) return AccountInfo.admin(
            approved = admin.getBoolean("approved") == true, role = admin.getString("role"), barangay = admin.getString("barangay"))

        val user = db.collection("users").document(uid).get().await()
        return AccountInfo.user(hasProfile = user.exists(), hasFullName = user.contains("fullName"))
    }

    override suspend fun admins(): List<AdminSummary> =
        db.collection("admins").get().await().documents.map { d ->
            AdminSummary(
                id = d.id,
                name = d.getString("displayName")?.takeIf { it.isNotBlank() } ?: d.getString("email") ?: d.id.take(6),
                email = d.getString("email").orEmpty(),
                approved = d.getBoolean("approved") == true,
                isCommandCenter = d.getString("role") == AccountInfo.ROLE_COMMAND_CENTER,
                barangay = d.getString("barangay")?.takeIf { it.isNotBlank() }
            )
        }.sortedWith(compareBy<AdminSummary> { it.approved }.thenBy { it.name.lowercase() })

    override suspend fun approveAdmin(uid: String) {
        db.collection("admins").document(uid).update("approved", true).await()
    }

    override suspend fun assignBarangay(uid: String, barangay: String?) {
        db.collection("admins").document(uid).update("barangay", barangay ?: com.google.firebase.firestore.FieldValue.delete()).await()
    }

    override suspend fun saveProfile(uid: String, data: Map<String, Any>) {
        db.collection("users").document(uid).set(data, SetOptions.merge()).await()
    }

    override suspend fun updateProfile(uid: String, data: Map<String, Any>) {
        db.collection("users").document(uid).update(data).await()
    }
}
