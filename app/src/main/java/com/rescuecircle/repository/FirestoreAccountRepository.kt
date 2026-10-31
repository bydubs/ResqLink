package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.model.AccountInfo
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.tasks.await

class FirestoreAccountRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : AccountRepository {

    override suspend fun getAccountInfo(uid: String): AccountInfo {
        // A Command Center account is a document named after the email; an email on its own counts as approved
        FirebaseRepository.commandCenterId(FirebaseAuth.getInstance().currentUser?.email)?.let { id ->
            val cc = db.collection(FirebaseRepository.COL_COMMAND).document(id).get().await()
            if (cc.exists()) return AccountInfo.commandCenter(approved = cc.getBoolean("approved") != false, displayName = cc.getString("displayName"))
        }

        val admin = db.collection("admins").document(uid).get().await()
        if (admin.exists()) return AccountInfo.admin(approved = admin.getBoolean("approved") == true, barangay = admin.getString("barangay"), displayName = admin.getString("displayName"))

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
                barangay = d.getString("barangay")?.takeIf { it.isNotBlank() }
            )
        }.sortedWith(compareBy<AdminSummary> { it.approved }.thenBy { it.name.lowercase() })

    override fun observePendingAdmins(onError: (Exception) -> Unit, onChange: (List<AdminSummary>) -> Unit): Subscription {
        val registration = db.collection("admins").whereEqualTo("approved", false)
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                onChange((snap?.documents ?: emptyList()).map { d ->
                    AdminSummary(
                        id = d.id,
                        name = d.getString("displayName")?.takeIf { it.isNotBlank() } ?: d.getString("email") ?: d.id.take(6),
                        email = d.getString("email").orEmpty(), approved = false, barangay = null
                    )
                }.sortedBy { it.name.lowercase() })
            }
        return Subscription { registration.remove() }
    }

    override suspend fun approveAdmin(uid: String) {
        db.collection("admins").document(uid).update("approved", true).await()
    }

    override suspend fun removeAdmin(uid: String) {
        db.collection("admins").document(uid).delete().await()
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
