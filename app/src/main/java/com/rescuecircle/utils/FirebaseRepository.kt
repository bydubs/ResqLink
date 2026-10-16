package com.rescuecircle.utils

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import android.content.Context
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await

/**
 * Single source of truth for all Firebase operations.
 */
object FirebaseRepository {

    private const val TAG = "FirebaseRepo"
    const val COL_USERS  = "users"
    const val COL_ADMINS = "admins"

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db   by lazy { FirebaseFirestore.getInstance() }

    val currentUser: FirebaseUser? get() = auth.currentUser
    val uid: String?               get() = auth.currentUser?.uid

    // ── AUTH ───────────────────────────────────────────────────

    suspend fun login(email: String, password: String): FirebaseUser {
        val result = auth.signInWithEmailAndPassword(email, password).await()
        return result.user ?: throw Exception("Login failed")
    }

    suspend fun registerUser(
        email: String,
        password: String,
        displayName: String,
        phone: String = ""
    ): FirebaseUser {
        val result = auth.createUserWithEmailAndPassword(email, password).await()
        val user   = result.user ?: throw Exception("Registration failed")
        
        saveProfile(user.uid, mapOf(
            "displayName" to displayName,
            "fullName"    to displayName,
            "phone"       to phone,
            "email"       to email,
            "createdAt"   to System.currentTimeMillis(),
            "role"        to "user"
        ))
        return user
    }

    suspend fun registerAdmin(
        email: String,
        password: String,
        displayName: String
    ): FirebaseUser {
        val result = auth.createUserWithEmailAndPassword(email, password).await()
        val user   = result.user ?: throw Exception("Registration failed")
        
        db.collection(COL_ADMINS).document(user.uid)
            .set(mapOf(
                "displayName" to displayName,
                "email"       to email,
                "createdAt"   to System.currentTimeMillis(),
                "role"        to "admin",
                // New admins cannot act as responders until an existing admin
                // (or the Firebase console) sets approved = true.
                "approved"    to false
            )).await()
        return user
    }

    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        phone: String = "",
        role: String  = "user"
    ): FirebaseUser = if (role == "admin") registerAdmin(email, password, displayName)
                      else registerUser(email, password, displayName, phone)

    fun logout() = auth.signOut()

    // ── PROFILE ────────────────────────────────────────────────

    suspend fun saveProfile(uid: String, data: Map<String, Any>) {
        db.collection(COL_USERS).document(uid).set(data, com.google.firebase.firestore.SetOptions.merge()).await()
    }

    suspend fun fetchProfile(): Map<String, Any>? {
        val uid = uid ?: return null
        val doc = db.collection(COL_USERS).document(uid).get().await()
        return if (doc.exists()) doc.data else null
    }

    /**
     * Fetches the latest profile from Firestore and syncs it to local SharedPreferences.
     */
    suspend fun syncProfileToPrefs(prefs: PrefsManager) {
        val data = fetchProfile() ?: return
        
        val name = (data["displayName"] as? String) ?: (data["fullName"] as? String) ?: "User"
        prefs.saveDisplayName(name)
        
        prefs.savePhone((data["phone"] as? String) ?: (data["contact"] as? String) ?: "")
        prefs.saveHomeAddress((data["address"] as? String) ?: "")
        prefs.saveOccupation((data["occupation"] as? String) ?: "")
        prefs.saveBloodType((data["bloodType"] as? String) ?: "")
        prefs.saveAllergies((data["allergies"] as? String) ?: "")
        prefs.saveEmergencyNumber((data["emergencyNumber"] as? String) ?: "")
        
        Log.d(TAG, "Profile synced to PrefsManager for $uid")
    }

    suspend fun fetchAdminProfile(): Map<String, Any>? {
        val uid = uid ?: return null
        val doc = db.collection(COL_ADMINS).document(uid).get().await()
        return if (doc.exists()) doc.data else null
    }

    enum class AdminStatus { NOT_ADMIN, PENDING_APPROVAL, APPROVED }

    suspend fun adminStatus(): AdminStatus {
        val profile = fetchAdminProfile() ?: return AdminStatus.NOT_ADMIN
        return if (profile["approved"] == true) AdminStatus.APPROVED else AdminStatus.PENDING_APPROVAL
    }

    suspend fun isAdmin(): Boolean = adminStatus() == AdminStatus.APPROVED

    // ── SOS / REPORTS ──────────────────────────────────────────

    suspend fun submitSos(sos: OfflineQueueManager.OfflineSos) {
        db.collection("sos_requests").add(sos.toMap()).await()
    }

    suspend fun submitReport(report: OfflineQueueManager.OfflineReport) {
        db.collection("reports").add(report.toMap()).await()
    }

    @Volatile private var queueUpload: QueueUpload? = null

    /** The one uploader of the offline queue, shared by every caller (see [QueueUpload]). */
    private fun queueUpload(ctx: Context): QueueUpload = queueUpload ?: synchronized(this) {
        queueUpload ?: run {
            val app = ctx.applicationContext
            QueueUpload(
                snapshot = {
                    QueueUpload.Snapshot(OfflineQueueManager.getPendingSos(app), OfflineQueueManager.getPendingReports(app))
                },
                start = { snap ->
                    val batch = db.batch()
                    snap.sos.forEach     { batch.set(db.collection("sos_requests").document(), it.toMap()) }
                    snap.reports.forEach { batch.set(db.collection("reports").document(), it.toMap()) }
                    val confirmed = CompletableDeferred<Unit>()
                    batch.commit().addOnCompleteListener { task ->
                        if (task.isSuccessful) confirmed.complete(Unit)
                        else confirmed.completeExceptionally(task.exception ?: IOException("Upload failed"))
                    }
                    confirmed
                },
                delivered = { snap ->
                    OfflineQueueManager.removeSos(app, snap.sos)
                    OfflineQueueManager.removeReports(app, snap.reports)
                    Log.d(TAG, "Flushed ${snap.sos.size} SOS + ${snap.reports.size} report(s).")
                }
            ).also { queueUpload = it }
        }
    }

    /**
     * Uploads everything in the offline queue. Safe to call from several places at once. Throws if
     * the server rejects it or doesn't confirm in time; the items stay queued and nothing is
     * sent twice by trying again.
     * @return number of (SOS, reports) synced.
     */
    suspend fun flushOfflineQueue(ctx: Context): Pair<Int, Int> = queueUpload(ctx).flush()
}
