package com.rescuecircle.model

/** Where a relayed SOS came from. The raw values are what `firestore.rules` accept. */
enum class SosSource(val raw: String) {
    SMS("sms_received"),
    DEEP_LINK("sms_deeplink")
}

/**
 * An SOS that reached this phone from someone else (by SMS or by a `rescuecircle://sos` link)
 * and is being saved for them. [userId] is the sender's identifier (phone or uid from the link),
 * and [relayedBy] is the signed-in account doing the saving; the rules require it to match the
 * writer so a relay can always be traced back to an account.
 */
data class RelayedSos(
    val userId: String,
    val userName: String,
    val latitude: Double,
    val longitude: Double,
    val reason: String,
    val timestamp: Long,
    val source: SosSource,
    val relayedBy: String
) {
    /** Exactly the fields `firestore.rules` allow for an SOS, and nothing else. */
    fun toMap(): Map<String, Any> = mapOf(
        "userId"        to userId,
        "userName"      to userName,
        "latitude"      to latitude,
        "longitude"     to longitude,
        "reason"        to reason,
        "timestamp"     to timestamp,
        "status"        to ReportStatus.PENDING.raw,
        "locationKnown" to true,
        "source"        to source.raw,
        "relayedBy"     to relayedBy
    )
}
