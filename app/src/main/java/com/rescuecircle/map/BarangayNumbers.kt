package com.rescuecircle.map

import android.content.Context
import android.util.Log
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.google.gson.JsonParser

/**
 * The saved number each Pateros barangay's SOS fallback text goes to, from `barangay_numbers.json`.
 * Bundled, so it works with no internet and needs no input from the user. A blank number means that
 * barangay gets no text.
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

    /** The saved numbers; empty if the asset is missing or unreadable. */
    fun load(context: Context): Map<String, String> = try {
        parse(context.applicationContext.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (e: Exception) {
        Log.w("BarangayNumbers", "Could not load $ASSET: ${e.message}")
        emptyMap()
    }
}
