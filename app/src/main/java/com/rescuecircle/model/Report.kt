package com.rescuecircle.model

import com.google.firebase.firestore.DocumentSnapshot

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
    val responderLon: Double? = null
) {
    /** Status with the "no status yet means pending" default most screens apply. */
    val statusOrPending: ReportStatus get() = status ?: ReportStatus.PENDING

    /** Display text for the type, "Incident" when the document has none. */
    val typeLabel: String get() = type?.displayName ?: "Incident"

    /** Firestore collection this report lives in. */
    val collection: String get() = if (isSos) SOS_COLLECTION else COLLECTION

    /** False when there is no position, or the 0,0 placeholder a report gets when filed without a GPS fix. */
    val hasLocation: Boolean
        get() = latitude != null && longitude != null && !(latitude == 0.0 && longitude == 0.0)

    /** Responders joined by [separator], falling back to the owning department, then "—". */
    fun respondersLabel(separator: String = ", "): String =
        responders.joinToString(separator).takeIf { it.isNotBlank() } ?: department ?: "—"

    companion object {
        const val COLLECTION = "reports"
        const val SOS_COLLECTION = "sos_requests"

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
                responderLon  = (data["responderLon"] as? Number)?.toDouble()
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
