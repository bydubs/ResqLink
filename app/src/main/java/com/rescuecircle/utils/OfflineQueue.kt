package com.rescuecircle.utils

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.rescuecircle.utils.OfflineQueueManager.OfflineReport
import com.rescuecircle.utils.OfflineQueueManager.OfflineSos

/** Where the queue keeps its JSON. SharedPreferences on the phone, a map in tests. */
interface QueueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

class PrefsQueueStore(ctx: Context) : QueueStore {
    private val prefs = ctx.getSharedPreferences("offline_queue", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
}

/**
 * The offline queue of SOS requests and incident reports waiting for the internet.
 *
 * Items are appended when a write can't go out, and removed only after a flush has really
 * uploaded them. Removal takes out exactly the flushed items, one for one, so anything queued
 * while the flush was running — even an identical-looking item — stays for the next flush.
 * Reads and writes are serialised across every instance, since the service, the report screen
 * and the flush all use it from different threads.
 */
class OfflineQueue(private val store: QueueStore) {

    private val gson = Gson()

    // ─── Reports ─────────────────────────────────────────────────────────────

    fun queueReport(data: OfflineReport) = synchronized(LOCK) {
        val list = read<OfflineReport>(KEY_REPORTS) + data
        write(KEY_REPORTS, list)
        Log.d(TAG, "Queued report offline. Total pending: ${list.size}")
    }

    fun getPendingReports(): List<OfflineReport> = synchronized(LOCK) { read(KEY_REPORTS) }

    fun removeReports(flushed: List<OfflineReport>) = synchronized(LOCK) {
        val remaining = removeEach(read<OfflineReport>(KEY_REPORTS), flushed)
        write(KEY_REPORTS, remaining)
        Log.d(TAG, "Removed ${flushed.size} synced report(s). Remaining: ${remaining.size}")
    }

    // ─── SOS ─────────────────────────────────────────────────────────────────

    fun queueSos(data: OfflineSos) = synchronized(LOCK) {
        val list = read<OfflineSos>(KEY_SOS) + data
        write(KEY_SOS, list)
        Log.d(TAG, "Queued SOS offline. Total pending: ${list.size}")
    }

    fun getPendingSos(): List<OfflineSos> = synchronized(LOCK) { read(KEY_SOS) }

    fun removeSos(flushed: List<OfflineSos>) = synchronized(LOCK) {
        val remaining = removeEach(read<OfflineSos>(KEY_SOS), flushed)
        write(KEY_SOS, remaining)
        Log.d(TAG, "Removed ${flushed.size} synced SOS record(s). Remaining: ${remaining.size}")
    }

    fun hasPending(): Boolean = synchronized(LOCK) {
        read<OfflineReport>(KEY_REPORTS).isNotEmpty() || read<OfflineSos>(KEY_SOS).isNotEmpty()
    }

    // ─── Storage ─────────────────────────────────────────────────────────────

    /** One occurrence of each item in [flushed] out of [pending]; unrelated and duplicate items stay. */
    private fun <T> removeEach(pending: List<T>, flushed: List<T>): List<T> {
        val remaining = pending.toMutableList()
        flushed.forEach { remaining.remove(it) }
        return remaining
    }

    private inline fun <reified T> read(key: String): List<T> {
        val json = store.getString(key) ?: return emptyList()
        return try {
            val type = TypeToken.getParameterized(List::class.java, T::class.java).type
            gson.fromJson<List<T>>(json, type) ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read $key: ${e.message}")
            emptyList()
        }
    }

    private fun write(key: String, list: List<Any>) = store.putString(key, gson.toJson(list))

    private companion object {
        const val TAG = "OfflineQueue"
        const val KEY_REPORTS = "offline_reports_v2"
        const val KEY_SOS = "offline_sos_v2"
        /** Shared by every OfflineQueue instance, since the facade makes a new one per call. */
        val LOCK = Any()
    }
}
