package com.rescuecircle.utils

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.model.CircleMember
import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    private val flushLock = Mutex()

    /**
     * Uploads everything in the offline queue. Safe to call from several places at once.
     * @return number of (SOS, reports) synced.
     */
    suspend fun flushOfflineQueue(ctx: Context): Pair<Int, Int> = flushLock.withLock {
        val pendingSos     = OfflineQueueManager.getPendingSos(ctx)
        val pendingReports = OfflineQueueManager.getPendingReports(ctx)
        if (pendingSos.isEmpty() && pendingReports.isEmpty()) return@withLock 0 to 0

        val batch = db.batch()
        pendingSos.forEach     { batch.set(db.collection("sos_requests").document(), it.toMap()) }
        pendingReports.forEach { batch.set(db.collection("reports").document(), it.toMap()) }
        batch.commit().await()

        OfflineQueueManager.removeSos(ctx, pendingSos)
        OfflineQueueManager.removeReports(ctx, pendingReports)
        Log.d(TAG, "Flushed ${pendingSos.size} SOS + ${pendingReports.size} report(s).")
        pendingSos.size to pendingReports.size
    }

    // ── CIRCLE MEMBERS ─────────────────────────────────────────

    suspend fun addCircleMember(member: CircleMember) {
        val uid = uid ?: return
        val ref = db.collection(COL_USERS).document(uid).collection("circle").document()
        val withId = member.copy(id = ref.id)
        ref.set(withId.toMap()).await()
    }

    suspend fun removeCircleMember(memberId: String) {
        val uid = uid ?: return
        db.collection(COL_USERS).document(uid).collection("circle").document(memberId).delete().await()
    }

    fun updateMemberLocationByPhone(phone: String, lat: Double, lon: Double) {
        val uid = uid ?: return
        db.collection(COL_USERS).document(uid).collection("circle")
            .whereEqualTo("phone", phone).get()
            .addOnSuccessListener { snap ->
                snap.documents.firstOrNull()?.reference?.update(
                    mapOf("latitude" to lat, "longitude" to lon,
                          "lastSeen" to System.currentTimeMillis(), "inEmergency" to true)
                )
            }
    }

    fun listenToCircle(onChange: (List<CircleMember>) -> Unit): ListenerRegistration? {
        val uid = uid ?: return null
        return db.collection(COL_USERS).document(uid).collection("circle")
            .addSnapshotListener { snap, err ->
                if (err != null) return@addSnapshotListener
                val members = snap?.documents?.mapNotNull { doc ->
                    @Suppress("UNCHECKED_CAST")
                    (doc.data as? Map<String, Any>)?.let { CircleMember.fromMap(doc.id, it) }
                } ?: emptyList()
                onChange(members)
            }
    }
}
