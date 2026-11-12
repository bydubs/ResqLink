package com.rescuecircle.model

import com.rescuecircle.utils.SosCode
import com.google.firebase.firestore.DocumentSnapshot
import com.rescuecircle.utils.GeoUtils

/**
 * One incident report or SOS request, read out of Firestore (`reports` or `sos_requests`).
 *
 * Previously every screen pulled fields out of the raw [DocumentSnapshot] with its own
 * `doc.getString("...") ?: default` calls, and the defaults drifted apart between screens.
 * This parses a document once into typed fields; screens keep their own display wording but
 * all read the same values.
 *
 * SOS requests have no `type`/`description`: [type] is null and the SOS `reason` is stored in
 * [description].
 */
data class Report(
    val id: String,
    val isSos: Boolean,
    val userId: String?,
    val userName: String?,
    /** null when the document has no type (always the case for SOS requests). */
    val type: IncidentType?,
    /** null when the document has no (or an unrecognized) status. */
    val status: ReportStatus?,
    val latitude: Double?,
    val longitude: Double?,
    val address: String?,
    val description: String?,
    val responders: List<String>,
    val department: String?,
    val victimName: String?,
    val victimContact: String?,
    val timestamp: Long,
    /** Set while a responder is on the way; cleared when the incident is completed. */
    val responderName: String? = null,
    val responderLat: Double? = null,
    val responderLon: Double? = null,
    /** What the admin's call-back found; [Verification.UNVERIFIED] until someone calls. */
    val verification: Verification = Verification.UNVERIFIED,
    val verificationNote: String? = null,
    val verifiedBy: String? = null,
    val verifiedAt: Long? = null,
    /** Barangay an admin set after asking the reporter where they are; beats the GPS position when GPS drifted. */
    val barangay: String? = null,
    /** Only on an SOS someone saved for another person: "sms_received" or "sms_deeplink" (see [SosSource]). */
    val source: String? = null,
    /** Metres the reporter's GPS fix could be off by; null on older reports and on SOS. */
    val accuracyM: Double? = null,
    /** The barangay admin the Command Center handed this to for verification (their uid), if any. */
    val assignedTo: String? = null,
    val assignedName: String? = null,
    /** Barangays the Command Center sent it to for response (names, as in the barangay map). */
    val sentTo: List<String> = emptyList(),
    /** The agency the verifier labelled it for (an [Agency.department] such as "Medical"); beats its type and SOS-ness. */
    val label: String? = null,
    /** Base64 JPEG the reporter attached (see PhotoCodec); only on incident reports. */
    val photo: String? = null,
    /** When the Command Center handed an overdue request on; restarts the [isExpired] clock without touching [timestamp], the time it was reported. */
    val handedOnAt: Long? = null
) {
    /** Handed to an admin or sent to a barangay: the Command Center is done with it. */
    val isRouted: Boolean get() = assignedTo != null || sentTo.isNotEmpty()

    /** Status with the "no status yet means pending" default most screens apply. */
    val statusOrPending: ReportStatus get() = status ?: ReportStatus.PENDING

    /** Display text for the type, "Incident" when the document has none. */
    val typeLabel: String get() = type?.displayName ?: "Incident"

    /** Unique across both collections (an SOS and a report can share an id). */
    val key: String get() = "$collection/$id"

    /** Firestore collection this report lives in. */
    val collection: String get() = if (isSos) SOS_COLLECTION else COLLECTION

    /** False when there is no position, or the 0,0 placeholder a report gets when filed without a GPS fix. */
    val hasLocation: Boolean
        get() = latitude != null && longitude != null && !(latitude == 0.0 && longitude == 0.0)

    /**
     * An unattended (pending/immediate) request older than [EXPIRY_MS]. Nobody picked it up in
     * that time, so the dashboard drops it rather than show a ghost request. Responding requests
     * never expire (someone is on it), and one with no timestamp can't be judged, so it stays.
     */
    fun isExpired(now: Long): Boolean =
        (statusOrPending == ReportStatus.PENDING || statusOrPending == ReportStatus.IMMEDIATE) &&
            timestamp > 0L && now - maxOf(timestamp, handedOnAt ?: 0L) > EXPIRY_MS

    /** Straight-line metres from ([lat], [lon]) to this report, or null when it has no location. */
    fun distanceFromM(lat: Double, lon: Double): Double? {
        val la = latitude; val lo = longitude
        return if (hasLocation && la != null && lo != null) GeoUtils.distanceMeters(lat, lon, la, lo) else null
    }

    /** Responders joined by [separator], falling back to the owning department, then "—". */
    fun respondersLabel(separator: String = ", "): String =
        responders.joinToString(separator).takeIf { it.isNotBlank() } ?: department ?: "—"

    companion object {
        const val COLLECTION = "reports"
        const val SOS_COLLECTION = "sos_requests"

        /** An unattended request this old is treated as expired (95 minutes). */
        const val EXPIRY_MS = 95 * 60_000L
        /** How often a screen that stays open should re-check for requests that have just expired. */
        const val EXPIRY_CHECK_MS = 60_000L

        /** Pure parsing step, kept free of Firestore types so it can be unit-tested. */
        fun fromMap(id: String, isSos: Boolean, data: Map<String, Any?>): Report {
            val rawType = data["type"] as? String
            return Report(
                id            = id,
                isSos         = isSos,
                userId        = data["userId"] as? String,
                userName      = data["userName"] as? String,
                type          = rawType?.takeIf { it.isNotBlank() }?.let { IncidentType.fromRaw(it) },
                status        = ReportStatus.fromRaw(data["status"] as? String),
                latitude      = (data["latitude"] as? Number)?.toDouble(),
                longitude     = (data["longitude"] as? Number)?.toDouble(),
                address       = data["address"] as? String,
                description   = if (isSos) data["reason"] as? String
                                else data["description"] as? String ?: data["reason"] as? String,
                responders    = (data["responders"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
                department    = data["department"] as? String,
                victimName    = data["victimName"] as? String,
                victimContact = data["victimContact"] as? String,
                timestamp     = (data["timestamp"] as? Number)?.toLong() ?: 0L,
                responderName = data["responderName"] as? String,
                responderLat  = (data["responderLat"] as? Number)?.toDouble(),
                responderLon  = (data["responderLon"] as? Number)?.toDouble(),
                verification     = Verification.fromRaw(data["verification"] as? String),
                verificationNote = data["verificationNote"] as? String,
                verifiedBy       = data["verifiedBy"] as? String,
                verifiedAt       = (data["verifiedAt"] as? Number)?.toLong(),
                barangay         = (data["barangay"] as? String)?.takeIf { it.isNotBlank() },
                source           = (data["source"] as? String)?.takeIf { it.isNotBlank() },
                accuracyM        = (data["accuracy"] as? Number)?.toDouble(),
                assignedTo       = (data["assignedTo"] as? String)?.takeIf { it.isNotBlank() },
                assignedName     = (data["assignedName"] as? String)?.takeIf { it.isNotBlank() },
                sentTo           = (data["sentTo"] as? List<*>)?.filterIsInstance<String>().orEmpty(),
                label            = (data["label"] as? String)?.takeIf { it.isNotBlank() },
                photo            = (data["photo"] as? String)?.takeIf { it.isNotBlank() },
                handedOnAt       = (data["handedOnAt"] as? Number)?.toLong()
            )
        }

        /**
         * An otherwise empty report carrying only its identity, for calls that just need to
         * address a document (e.g. Navigation only knows the doc id and whether it is an SOS).
         */
        fun reference(id: String, isSos: Boolean): Report = fromMap(id, isSos, emptyMap())

        fun fromDocument(doc: DocumentSnapshot, isSos: Boolean): Report =
            fromMap(doc.id, isSos, doc.data ?: emptyMap())
    }
}

/**
 * One row per sender and kind: a person who sends SOS, or files incident reports, again and again leaves
 * several open requests, so only the newest is listed. Completed ones, and ones with no sender id, are left as they are.
 * What the Command Center does to it reaches the sender's other open requests too (see the repository's writes).
 */
fun List<Report>.latestOpenPerSender(): List<Report> {
    val rows = withoutLateOriginals()
    fun open(r: Report) = r.userId != null && r.status != ReportStatus.COMPLETED
    val newest = rows.filter(::open).groupBy { listOf(it.isSos, it.userId) }.mapValues { (_, v) -> v.maxBy { it.timestamp } }
    return rows.filter { !open(it) || newest.getValue(listOf(it.isSos, it.userId)) === it }
}

/**
 * An SOS pressed offline is on the server twice: the text copy an admin phone saved, and the original that arrives when the
 * sender is back online (see [lateSosTwin]). They are different senders (a phone number and an account), so the sender rule
 * above cannot join them; this lists the copy only. An original whose copy is not in the list stays.
 */
private fun List<Report>.withoutLateOriginals(): List<Report> {
    val copies = filter { it.isSos && it.source == SosSource.SMS.raw }
    if (copies.isEmpty()) return this
    return filterNot { r -> r.isSos && r.source == null && lateSosTwin(r, copies.filter { SosCode.sameFirstName(it.userName, r.userName) }) != null }
}
