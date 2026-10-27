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
    val hasFullName: Boolean,
    /** The admin document's role is "command_center": it confirms reports, assigns barangays and sees every barangay. */
    val isCommandCenter: Boolean = false,
    /** The barangay the Command Center assigned to this admin, if any. */
    val barangay: String? = null
) {
    /** An admin account an approved admin (or the console) has not approved yet. */
    val awaitingApproval: Boolean get() = isAdmin && !adminApproved

    companion object {
        /** The `role` an admin document carries once the Command Center promoted it (set in Firestore). */
        const val ROLE_COMMAND_CENTER = "command_center"

        fun admin(approved: Boolean, role: String? = null, barangay: String? = null) = AccountInfo(
            true, approved, hasUserProfile = false, hasFullName = false,
            isCommandCenter = role == ROLE_COMMAND_CENTER, barangay = barangay?.takeIf { it.isNotBlank() }
        )
        fun user(hasProfile: Boolean, hasFullName: Boolean) =
            AccountInfo(false, false, hasProfile, hasFullName && hasProfile)
    }
}

/** One admin account as the Command Center sees it when approving and assigning barangays. */
data class AdminSummary(
    val id: String,
    val name: String,
    val email: String,
    val approved: Boolean,
    val isCommandCenter: Boolean,
    val barangay: String?
) {
    /** "Waiting for approval", "Command Center", the assigned barangay, or "No barangay yet". */
    val status: String get() = when {
        !approved -> "Waiting for approval"
        isCommandCenter -> "Command Center"
        else -> barangay ?: "No barangay yet"
    }
}
