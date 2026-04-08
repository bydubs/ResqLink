package com.rescuecircle.utils

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.model.CircleMember
import kotlinx.coroutines.tasks.await

/**
 * Single source of truth for all Firebase operations.
 *
 * Firestore structure:
 *   users/
 *     {uid}/
 *       profile/
 *         displayName, phone
 *       circle/
 *         {memberId}/ → CircleMember fields
 */
object FirebaseRepository {

    private const val TAG = "FirebaseRepo"

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db   by lazy { FirebaseFirestore.getInstance() }

    // ── Current user ───────────────────────────────────────────
    val currentUser: FirebaseUser? get() = auth.currentUser
    val uid: String?               get() = auth.currentUser?.uid

    // ── AUTH ───────────────────────────────────────────────────

    /**
     * Register with email + password + displayName + phone.
     * Creates Firestore profile document after successful auth.
     * @throws Exception on failure — catch in ViewModel/Activity
     */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        phone: String
    ): FirebaseUser {
        val result = auth.createUserWithEmailAndPassword(email, password).await()
        val user   = result.user ?: throw Exception("Registration failed")

        // Save profile to Firestore so it's accessible later
        db.collection("users").document(user.uid)
            .collection("profile").document("info")
            .set(mapOf("displayName" to displayName, "phone" to phone, "email" to email))
            .await()

        Log.d(TAG, "Registered: ${user.uid}")
        return user
    }

    /** Login with email + password. */
    suspend fun login(email: String, password: String): FirebaseUser {
        val result = auth.signInWithEmailAndPassword(email, password).await()
        return result.user ?: throw Exception("Login failed")
    }

    /** Sign out. */
    fun logout() = auth.signOut()

    // ── PROFILE ────────────────────────────────────────────────

    /** Fetch the user's display name and phone from Firestore. */
    suspend fun fetchProfile(): Map<String, Any>? {
        val uid = uid ?: return null
        return try {
            db.collection("users").document(uid)
                .collection("profile").document("info")
                .get().await().data
        } catch (e: Exception) {
            Log.e(TAG, "fetchProfile failed: ${e.message}")
            null
        }
    }

    // ── CIRCLE MEMBERS ─────────────────────────────────────────

    /**
     * Add a new circle member to Firestore.
     * Firestore auto-generates the document ID.
     */
    suspend fun addCircleMember(member: CircleMember) {
        val uid = uid ?: return
        val ref = db.collection("users").document(uid)
            .collection("circle").document()
        val withId = member.copy(id = ref.id)
        ref.set(withId.toMap()).await()
        Log.d(TAG, "Added member: ${member.name}")
    }

    /** Delete a member by their Firestore document ID. */
    suspend fun removeCircleMember(memberId: String) {
        val uid = uid ?: return
        db.collection("users").document(uid)
            .collection("circle").document(memberId)
            .delete().await()
    }

    /**
     * Update a member's location after an SOS SMS arrives.
     * Looks up member by phone number.
     */
    fun updateMemberLocationByPhone(phone: String, lat: Double, lon: Double) {
        val uid = uid ?: return
        db.collection("users").document(uid).collection("circle")
            .whereEqualTo("phone", phone).get()
            .addOnSuccessListener { snap ->
                snap.documents.firstOrNull()?.reference?.update(
                    mapOf(
                        "latitude"    to lat,
                        "longitude"   to lon,
                        "lastSeen"    to System.currentTimeMillis(),
                        "inEmergency" to true
                    )
                )
            }
    }

    /**
     * Listen to circle member changes in real-time.
     * Returns a ListenerRegistration — call remove() to stop.
     */
    fun listenToCircle(onChange: (List<CircleMember>) -> Unit): ListenerRegistration? {
        val uid = uid ?: return null
        return db.collection("users").document(uid).collection("circle")
            .addSnapshotListener { snap, err ->
                if (err != null) { Log.e(TAG, "Circle listener error: ${err.message}"); return@addSnapshotListener }
                val members = snap?.documents?.mapNotNull { doc ->
                    @Suppress("UNCHECKED_CAST")
                    (doc.data as? Map<String, Any>)?.let { CircleMember.fromMap(doc.id, it) }
                } ?: emptyList()
                onChange(members)
            }
    }

    /** One-shot fetch of circle members (used on first load). */
    suspend fun fetchCircleMembers(): List<CircleMember> {
        val uid = uid ?: return emptyList()
        return try {
            db.collection("users").document(uid).collection("circle")
                .get().await().documents.mapNotNull { doc ->
                    @Suppress("UNCHECKED_CAST")
                    (doc.data as? Map<String, Any>)?.let { CircleMember.fromMap(doc.id, it) }
                }
        } catch (e: Exception) {
            Log.e(TAG, "fetchCircle failed: ${e.message}")
            emptyList()
        }
    }
}
