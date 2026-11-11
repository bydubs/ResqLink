package com.rescuecircle.map

import android.content.Context
import android.util.Log
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.google.firebase.firestore.FirebaseFirestore
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.tasks.await

/**
 * The saved number each Pateros barangay's SOS fallback text goes to, from `barangay_numbers.json`.
 * The bundled numbers work with no internet. A barangay admin can type their own in Settings; it is saved to
 * Firestore `barangay_numbers/{barangay}`, every phone caches it on [refresh], and it replaces the bundled one.
 * A blank number means that barangay gets no text.
 */
object BarangayNumbers {
    private const val ASSET = "barangay_numbers.json"

    /** Barangay name to number from the asset's JSON; blank numbers and keys starting with "_" are skipped. */
    fun parse(json: String): Map<String, String> {
        return JsonParser.parseString(json).asJsonObject.entrySet()
            .filter { !it.key.startsWith("_") }
            .mapNotNull { (k, v) -> v.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it } }
            .toMap()
    }

    /** (barangay name, number) for the barangay [lat],[lon] is in, or null outside them or with no saved number. */
    fun numberFor(numbers: Map<String, String>, barangays: List<AreaBorder>, lat: Double, lon: Double): Pair<String, String>? {
        val name = Areas.nameOf(barangays, lat, lon).takeIf { it != Areas.OUTSIDE } ?: return null
        return numbers[name]?.let { name to it }
    }

    private const val COLLECTION = "barangay_numbers"
    private fun cache(context: Context) = context.applicationContext.getSharedPreferences(COLLECTION, Context.MODE_PRIVATE)

    /** The saved numbers: the bundled ones, replaced by what admins saved (cached from the last [refresh]). */
    fun load(context: Context): Map<String, String> {
        val bundled = try {
            parse(context.applicationContext.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
        } catch (e: Exception) {
            Log.w("BarangayNumbers", "Could not load $ASSET: ${e.message}")
            emptyMap()
        }
        val typed = try { parse(cache(context).getString("json", "{}")!!) } catch (e: Exception) { emptyMap() }
        return bundled + typed
    }

    /** Fetches the admins' numbers and caches them for offline use; offline it keeps the last copy. */
    suspend fun refresh(context: Context) {
        val docs = try { FirebaseFirestore.getInstance().collection(COLLECTION).get().await() } catch (e: Exception) { return }
        val json = JsonObject().apply { docs.forEach { addProperty(it.id, it.getString("number") ?: "") } }
        cache(context).edit().putString("json", json.toString()).apply()
    }

    /** Saves [number] as [barangay]'s number for every phone (blank clears it). Throws if the write is refused or offline. */
    suspend fun save(context: Context, barangay: String, number: String) {
        FirebaseFirestore.getInstance().collection(COLLECTION).document(barangay).set(mapOf("number" to number)).await()
        refresh(context)
    }
}
