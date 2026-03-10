package com.rescuecircle.utils

import android.content.Context
import com.rescuecircle.model.LocationModel

class PrefsManager(context: Context) {
    private val p = context.getSharedPreferences("rescue_prefs", Context.MODE_PRIVATE)

    fun saveDisplayName(name: String) = p.edit().putString("display_name", name).apply()
    fun getDisplayName(): String      = p.getString("display_name", "User") ?: "User"

    fun savePhone(phone: String)      = p.edit().putString("phone", phone).apply()
    fun getPhone(): String           = p.getString("phone", "") ?: ""

    fun saveLastLocation(loc: LocationModel) {
        p.edit().apply {
            putFloat("last_lat", loc.latitude.toFloat())
            putFloat("last_lon", loc.longitude.toFloat())
            putFloat("last_acc", loc.accuracy)
            putLong("last_time", loc.timestamp)
            apply()
        }
    }

    fun getLastLocation(): LocationModel? {
        val lat = p.getFloat("last_lat", 0f)
        if (lat == 0f) return null
        return LocationModel(
            lat.toDouble(),
            p.getFloat("last_lon", 0f).toDouble(),
            p.getFloat("last_acc", 0f),
            p.getLong("last_time", 0L)
        )
    }

    fun isEmergencyMode(): Boolean     = p.getBoolean("emergency_mode", false)
    fun setEmergencyMode(on: Boolean) = p.edit().putBoolean("emergency_mode", on).apply()

    // ── NEW: Personal Details ─────────────────────────────────
    fun saveAge(age: String)           = p.edit().putString("age", age).apply()
    fun getAge(): String              = p.getString("age", "") ?: ""

    fun saveGender(gender: String)     = p.edit().putString("gender", gender).apply()
    fun getGender(): String            = p.getString("gender", "") ?: ""

    fun saveHomeAddress(addr: String)  = p.edit().putString("home_addr", addr).apply()
    fun getHomeAddress(): String       = p.getString("home_addr", "") ?: ""

    fun saveWorkAddress(addr: String)  = p.edit().putString("work_addr", addr).apply()
    fun getWorkAddress(): String       = p.getString("work_addr", "") ?: ""
}
