package com.rescuecircle.utils

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.rescuecircle.model.LocationModel

/**
 * Lightweight SharedPreferences wrapper for offline-only data:
 *   - Last GPS location (offline cache)
 *   - Emergency mode toggle
 *
 * NOTE: User auth is now Firebase Auth.
 *       Circle members are now Firestore.
 *       Only truly local/offline data lives here.
 */
class PrefsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("rescue_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    // ── Last known location (offline GPS cache) ────────────────
    fun saveLastLocation(loc: LocationModel) {
        prefs.edit().putString("last_location", gson.toJson(loc)).apply()
    }
    fun getLastLocation(): LocationModel? {
        val json = prefs.getString("last_location", null) ?: return null
        return gson.fromJson(json, LocationModel::class.java)
    }

    // ── Emergency mode ─────────────────────────────────────────
    fun setEmergencyMode(on: Boolean) = prefs.edit().putBoolean("emergency_mode", on).apply()
    fun isEmergencyMode(): Boolean    = prefs.getBoolean("emergency_mode", false)

    // ── Display name cache (set after Firebase login) ──────────
    fun saveDisplayName(name: String) = prefs.edit().putString("display_name", name).apply()
    fun getDisplayName(): String      = prefs.getString("display_name", "User") ?: "User"

    // ── Phone number (for SMS sender identity) ─────────────────
    fun savePhone(phone: String) = prefs.edit().putString("phone", phone).apply()
    fun getPhone(): String       = prefs.getString("phone", "") ?: ""
}
