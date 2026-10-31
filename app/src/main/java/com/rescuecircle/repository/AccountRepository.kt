package com.rescuecircle.repository

import com.rescuecircle.model.AccountInfo
import com.rescuecircle.model.AdminSummary

/** Account role lookups and profile writes, so sign-in and profile screens don't touch Firestore. */
interface AccountRepository {
    /** Admin lookup first, then the user profile if the account is not an admin. Throws if unreachable. */
    suspend fun getAccountInfo(uid: String): AccountInfo

    /** Creates or merges [data] into the user's profile. */
    suspend fun saveProfile(uid: String, data: Map<String, Any>)

    /** Updates fields of an existing profile; fails if the profile does not exist. */
    suspend fun updateProfile(uid: String, data: Map<String, Any>)

    /** Every admin account, those waiting for approval first (the Command Center's list). */
    suspend fun admins(): List<AdminSummary>

    /** Calls [onChange] with the admins waiting for approval, now and whenever someone signs up or is approved. */
    fun observePendingAdmins(onError: (Exception) -> Unit, onChange: (List<AdminSummary>) -> Unit): Subscription

    /** Approves admin [uid]; only the Command Center may (firestore.rules). */
    suspend fun approveAdmin(uid: String)

    /** Removes admin [uid]'s admin profile (a sign-up not approved, or an admin taken away); only the Command Center may. */
    suspend fun removeAdmin(uid: String)

    /** Assigns [barangay] to admin [uid], or clears it with null; only the Command Center may. */
    suspend fun assignBarangay(uid: String, barangay: String?)
}
