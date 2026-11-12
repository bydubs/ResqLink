package com.rescuecircle.utils

import android.content.Context
import com.rescuecircle.model.LocationModel

class PrefsManager(context: Context) {
    private val p = context.getSharedPreferences("rescue_prefs", Context.MODE_PRIVATE)

    fun saveDisplayName(name: String) = p.edit().putString("display_name", name).apply()
    fun getDisplayName(): String      = p.getString("display_name", "User") ?: "User"

    /** Whether the latest SOS went out by text to somebody, which the home card says while it is still waiting to upload. */
    fun setSosTexted(texted: Boolean) = p.edit().putBoolean("sos_texted", texted).apply()
    fun isSosTexted(): Boolean = p.getBoolean("sos_texted", false)

    /** A responder heard of by text while offline (the app cannot read the server): which step, name, ETA and when the text came. */
    class SmsResponder(val stage: ResponderText.Stage, val name: String?, val eta: String?, val atMs: Long)

    fun setSmsResponder(stage: ResponderText.Stage, name: String?, eta: String?, atMs: Long) =
        p.edit().putString("sms_stage", stage.name).putString("sms_responder", name ?: "").putString("sms_responder_eta", eta ?: "")
            .putLong("sms_responder_at", atMs).apply()
    fun clearSmsResponder() = p.edit().remove("sms_stage").remove("sms_responder").remove("sms_responder_eta").remove("sms_responder_at").apply()
    /** The text-announced responder, or null when there is none or it is too old: "resolved" stays up 10 minutes while the phone is offline (back online the server's All Clear replaces it), the others 3 hours. */
    fun getSmsResponder(nowMs: Long): SmsResponder? {
        val at = p.getLong("sms_responder_at", 0L)
        val stage = runCatching { ResponderText.Stage.valueOf(p.getString("sms_stage", "") ?: "") }.getOrNull() ?: return null
        val maxAge = if (stage == ResponderText.Stage.DONE) 10 * 60_000L else 3 * 60 * 60_000L
        if (at == 0L || nowMs - at > maxAge) return null
        return SmsResponder(stage, p.getString("sms_responder", "")?.takeIf { it.isNotEmpty() }, p.getString("sms_responder_eta", "")?.takeIf { it.isNotEmpty() }, at)
    }

    fun savePhone(phone: String)      = p.edit().putString("phone", phone).apply()
    fun getPhone(): String           = p.getString("phone", "") ?: ""

    /** Forgets the signed-in person's details on this phone, so the next account does not start with them. */
    fun clearProfile() = p.edit().apply {
        listOf("display_name", "phone", "age", "gender", "home_addr", "work_addr", "blood_type", "allergies", "occupation",
            "emergency_num", "emergency_name", "emergency_num2", "emergency_name2", "emergency_num3", "emergency_name3")
            .forEach { remove(it) }
    }.apply()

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

    // ── Personal Details ──────────────────────────────────────
    fun getAge(): String              = p.getString("age", "") ?: ""


    fun saveHomeAddress(addr: String)  = p.edit().putString("home_addr", addr).apply()
    fun getHomeAddress(): String       = p.getString("home_addr", "") ?: ""


    fun saveBloodType(type: String)    = p.edit().putString("blood_type", type).apply()
    fun getBloodType(): String         = p.getString("blood_type", "") ?: ""

    fun saveAllergies(all: String)     = p.edit().putString("allergies", all).apply()
    fun getAllergies(): String        = p.getString("allergies", "") ?: ""

    fun saveOccupation(occ: String)    = p.edit().putString("occupation", occ).apply()
    fun getOccupation(): String        = p.getString("occupation", "") ?: ""

    fun saveEmergencyNumber(num: String)  = p.edit().putString("emergency_num", num).apply()
    fun getEmergencyNumber(): String      = p.getString("emergency_num", "") ?: ""

    fun saveEmergencyName(name: String)   = p.edit().putString("emergency_name", name).apply()
    fun getEmergencyName(): String        = p.getString("emergency_name", "") ?: ""

    fun saveEmergencyNumber2(num: String) = p.edit().putString("emergency_num2", num).apply()
    fun getEmergencyNumber2(): String     = p.getString("emergency_num2", "") ?: ""

    fun saveEmergencyName2(name: String)  = p.edit().putString("emergency_name2", name).apply()
    fun getEmergencyName2(): String       = p.getString("emergency_name2", "") ?: ""

    fun saveEmergencyNumber3(num: String) = p.edit().putString("emergency_num3", num).apply()
    fun getEmergencyNumber3(): String     = p.getString("emergency_num3", "") ?: ""

    fun saveEmergencyName3(name: String)  = p.edit().putString("emergency_name3", name).apply()
    fun getEmergencyName3(): String       = p.getString("emergency_name3", "") ?: ""

    /** Returns all non-blank emergency numbers */
    fun getAllEmergencyNumbers(): List<String> =
        listOf(getEmergencyNumber(), getEmergencyNumber2(), getEmergencyNumber3())
            .filter { it.isNotBlank() }

    /** Returns all non-blank emergency contacts as (name, number) pairs */
    fun getAllEmergencyContacts(): List<Pair<String, String>> =
        listOf(
            getEmergencyName()  to getEmergencyNumber(),
            getEmergencyName2() to getEmergencyNumber2(),
            getEmergencyName3() to getEmergencyNumber3()
        ).filter { it.second.isNotBlank() }
}
