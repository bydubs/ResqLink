package com.rescuecircle.utils

import android.util.Log
import com.rescuecircle.model.LocationModel
import com.rescuecircle.model.ReportStatus

/**
 * Sends one SOS out: a text to each emergency contact, then the record to Firestore — or, if there
 * is no internet or the write fails, into the offline queue so it is uploaded later. Taken out of
 * LocationService (which keeps deciding *whether* to send: the rate limit, the location lookup) so
 * that the sequence itself can be unit-tested with the sending, uploading and queueing faked.
 *
 * The SMS goes first and never depends on the network: the whole point is to reach people when
 * the internet is down.
 */
class SosDispatcher(
    private val sendSms: (number: String, message: String) -> Unit,
    private val submit: suspend (OfflineQueueManager.OfflineSos) -> Unit,
    private val queue: (OfflineQueueManager.OfflineSos) -> Unit,
    private val isOnline: () -> Boolean
) {
    class Request(
        val displayName: String,
        val reason: String,
        /** Appended to each text, e.g. " (2/5)" for automatic SOS; empty for a manual one. */
        val countSuffix: String,
        /** (name, number) of each emergency contact. */
        val contacts: List<Pair<String, String>>,
        /** The signed-in user, or null — rules reject an SOS write without one. */
        val uid: String?,
        /** Best known position, or null if there is none at all. */
        val fix: LocationModel?,
        /** Place text for [fix], or null with no fix. */
        val place: String?,
        val nowMs: Long
    )

    enum class Outcome {
        /** Written to Firestore. */
        SUBMITTED,
        /** Saved to the offline queue (no internet, or the write failed). */
        QUEUED,
        /** Texts only: nobody is signed in, so there is nothing to write. */
        SMS_ONLY
    }

    suspend fun dispatch(r: Request): Outcome {
        val lat = r.fix?.latitude ?: 0.0
        val lon = r.fix?.longitude ?: 0.0
        val location = SmsHelper.formatSosLocation(r.place, r.nowMs - (r.fix?.timestamp ?: r.nowMs))

        // The code an admin can paste into the admin app; none without a position to carry.
        val code = r.fix?.let { SosCode.encode(r.displayName, lat, lon, r.nowMs) }

        // 1. Text every emergency contact
        if (r.contacts.isEmpty()) Log.w(TAG, "No emergency contacts set — no SOS SMS to send")
        r.contacts.forEachIndexed { idx, (contactName, contactNum) ->
            val msg = SmsHelper.buildSosMessage(r.displayName, lat, lon, r.reason,
                recipientName = contactName,
                templateIndex = idx,
                locationLink = location) + r.countSuffix + (code?.let { " $it" } ?: "")
            // One failing text must not stop the others, or the Firestore record
            try { sendSms(contactNum, msg) }
            catch (e: Exception) { Log.e(TAG, "SMS to a contact failed: ${e.message}") }
        }

        // 2. The Firestore record needs a signed-in user
        val uid = r.uid
        if (uid == null) {
            Log.w(TAG, "Not signed in — SOS sent by SMS only")
            return Outcome.SMS_ONLY
        }
        val sos = OfflineQueueManager.OfflineSos(
            userId = uid, userName = r.displayName,
            latitude = lat, longitude = lon,
            reason = r.reason, status = ReportStatus.PENDING.raw, timestamp = r.nowMs,
            locationKnown = r.fix != null
        )
        if (!isOnline()) {
            queue(sos)
            Log.w(TAG, "SOS queued offline (no internet). Will sync when online.")
            return Outcome.QUEUED
        }
        return try {
            submit(sos)
            Outcome.SUBMITTED
        } catch (e: Exception) {
            Log.e(TAG, "SOS Firestore write failed — queueing: ${e.message}")
            queue(sos)
            Outcome.QUEUED
        }
    }

    private companion object { const val TAG = "SosDispatcher" }
}
