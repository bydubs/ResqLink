package com.rescuecircle.model

/**
 * What Firestore knows about a signed-in account, used to decide where to send them after
 * sign-in or on app start. Replaces the nested `admins` / `users` document lookups that the
 * Splash and Login screens each did by hand.
 *
 * An account is looked up as an admin first; only if it is not one is the user profile checked.
 */
data class AccountInfo(
    /** An `admins/{uid}` document exists. */
    val isAdmin: Boolean,
    /** That document has `approved == true`. */
    val adminApproved: Boolean,
    /** A `users/{uid}` document exists (only checked when not an admin). */
    val hasUserProfile: Boolean,
    /** That profile has a `fullName`, i.e. the sign-up questions were completed. */
    val hasFullName: Boolean
) {
    /** An admin account an approved admin (or the console) has not approved yet. */
    val awaitingApproval: Boolean get() = isAdmin && !adminApproved

    companion object {
        fun admin(approved: Boolean) = AccountInfo(true, approved, hasUserProfile = false, hasFullName = false)
        fun user(hasProfile: Boolean, hasFullName: Boolean) =
            AccountInfo(false, false, hasProfile, hasFullName && hasProfile)
    }
}
