package com.rescuecircle.utils

import android.content.Context
import com.rescuecircle.model.ReportStatus

/**
 * Persists pending Firestore writes (reports + SOS) to SharedPreferences when offline.
 * Flushed automatically by LocationService once internet is restored.
 *
 * This object is the Android-facing entry point; the queue logic itself is [OfflineQueue], which
 * only needs a [QueueStore] and so can be unit-tested without a device.
 */
object OfflineQueueManager {

    private fun queue(ctx: Context) = OfflineQueue(PrefsQueueStore(ctx))

    // ─── Reports ─────────────────────────────────────────────────────────────

    fun queueReport(ctx: Context, data: OfflineReport) = queue(ctx).queueReport(data)

    fun getPendingReports(ctx: Context): List<OfflineReport> = queue(ctx).getPendingReports()

    /** Removes only the given reports, so items queued during a flush are kept. */
    fun removeReports(ctx: Context, flushed: List<OfflineReport>) = queue(ctx).removeReports(flushed)

    // ─── SOS ─────────────────────────────────────────────────────────────────

    fun queueSos(ctx: Context, data: OfflineSos) = queue(ctx).queueSos(data)

    fun getPendingSos(ctx: Context): List<OfflineSos> = queue(ctx).getPendingSos()

    /** Removes only the given SOS records, so items queued during a flush are kept. */
    fun removeSos(ctx: Context, flushed: List<OfflineSos>) = queue(ctx).removeSos(flushed)

    fun hasPending(ctx: Context) = queue(ctx).hasPending()

    // ─── Data classes ─────────────────────────────────────────────────────────

    data class OfflineReport(
        val userId:        String  = "",
        val userName:      String  = "",
        val type:          String  = "",
        val department:    String  = "",
        val responders:    List<String> = emptyList(),
        val victimName:    String  = "",
        val victimContact: String  = "",
        val description:   String  = "",
        val latitude:      Double  = 0.0,
        val longitude:     Double  = 0.0,
        val address:       String  = "",
        val status:        String  = ReportStatus.PENDING.raw,
        val timestamp:     Long    = System.currentTimeMillis(),
        /** Metres the GPS fix could be off by; null when unknown (last-known fallback, or queued by an older app). */
        val accuracy:      Float?  = null,
        /** Base64 JPEG from [PhotoCodec]; null when none was attached. */
        val photo:         String? = null
    ) {
        fun toMap(): Map<String, Any> = mapOf(
            "userId"        to userId,
            "userName"      to userName,
            "type"          to type,
            "department"    to department,
            "responders"    to responders,
            "victimName"    to victimName,
            "victimContact" to victimContact,
            "description"   to description,
            "latitude"      to latitude,
            "longitude"     to longitude,
            "address"       to address,
            "status"        to status,
            "timestamp"     to timestamp
        ) + listOfNotNull(accuracy?.let { "accuracy" to it }, photo?.let { "photo" to it })
    }

    data class OfflineSos(
        val userId:    String = "",
        val userName:  String = "",
        val latitude:  Double = 0.0,
        val longitude: Double = 0.0,
        val reason:    String = "",
        val status:    String = ReportStatus.PENDING.raw,
        val timestamp: Long   = System.currentTimeMillis(),
        val locationKnown: Boolean = true
    ) {
        fun toMap(): Map<String, Any> = mapOf(
            "userId"        to userId,
            "userName"      to userName,
            "latitude"      to latitude,
            "longitude"     to longitude,
            "reason"        to reason,
            "timestamp"     to timestamp,
            "status"        to status,
            "locationKnown" to locationKnown
        )
    }
}

