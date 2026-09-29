package com.rescuecircle.utils

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.rescuecircle.model.ReportStatus

/**
 * Persists pending Firestore writes (reports + SOS) to SharedPreferences when offline.
 * Flushed automatically by LocationService once internet is restored.
 */
object OfflineQueueManager {

    private const val TAG         = "OfflineQueue"
    private const val KEY_REPORTS = "offline_reports_v2"
    private const val KEY_SOS     = "offline_sos_v2"
    private val gson              = Gson()

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("offline_queue", Context.MODE_PRIVATE)

    // ─── Reports ─────────────────────────────────────────────────────────────

    fun queueReport(ctx: Context, data: OfflineReport) {
        val list = getPendingReports(ctx).toMutableList()
        list.add(data)
        prefs(ctx).edit().putString(KEY_REPORTS, gson.toJson(list)).apply()
        Log.d(TAG, "Queued report offline. Total pending: ${list.size}")
    }

    fun getPendingReports(ctx: Context): List<OfflineReport> {
        val json = prefs(ctx).getString(KEY_REPORTS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<OfflineReport>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read offline reports: ${e.message}")
            emptyList()
        }
    }

    /** Removes only the given reports, so items queued during a flush are kept. */
    fun removeReports(ctx: Context, flushed: List<OfflineReport>) {
        val remaining = getPendingReports(ctx) - flushed.toSet()
        prefs(ctx).edit().putString(KEY_REPORTS, gson.toJson(remaining)).apply()
        Log.d(TAG, "Removed ${flushed.size} synced report(s). Remaining: ${remaining.size}")
    }

    // ─── SOS ─────────────────────────────────────────────────────────────────

    fun queueSos(ctx: Context, data: OfflineSos) {
        val list = getPendingSos(ctx).toMutableList()
        list.add(data)
        prefs(ctx).edit().putString(KEY_SOS, gson.toJson(list)).apply()
        Log.d(TAG, "Queued SOS offline. Total pending: ${list.size}")
    }

    fun getPendingSos(ctx: Context): List<OfflineSos> {
        val json = prefs(ctx).getString(KEY_SOS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<OfflineSos>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read offline SOS: ${e.message}")
            emptyList()
        }
    }

    /** Removes only the given SOS records, so items queued during a flush are kept. */
    fun removeSos(ctx: Context, flushed: List<OfflineSos>) {
        val remaining = getPendingSos(ctx) - flushed.toSet()
        prefs(ctx).edit().putString(KEY_SOS, gson.toJson(remaining)).apply()
        Log.d(TAG, "Removed ${flushed.size} synced SOS record(s). Remaining: ${remaining.size}")
    }

    fun hasPending(ctx: Context) =
        getPendingReports(ctx).isNotEmpty() || getPendingSos(ctx).isNotEmpty()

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
        val timestamp:     Long    = System.currentTimeMillis()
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
        )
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

