package com.rescuecircle.repository

import com.rescuecircle.model.AccountInfo

/** Account role lookups and profile writes, so sign-in and profile screens don't touch Firestore. */
interface AccountRepository {
    /** Admin lookup first, then the user profile if the account is not an admin. Throws if unreachable. */
    suspend fun getAccountInfo(uid: String): AccountInfo

    /** Creates or merges [data] into the user's profile. */
    suspend fun saveProfile(uid: String, data: Map<String, Any>)

    /** Updates fields of an existing profile; fails if the profile does not exist. */
    suspend fun updateProfile(uid: String, data: Map<String, Any>)
}
