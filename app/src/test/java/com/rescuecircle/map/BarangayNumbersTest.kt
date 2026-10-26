package com.rescuecircle.map

import com.rescuecircle.model.AreaBorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarangayNumbersTest {
    private val a = AreaBorder("A", listOf(listOf(0.0 to 0.0, 0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0)))
    private val b = AreaBorder("B", listOf(listOf(0.0 to 3.0, 0.0 to 5.0, 2.0 to 5.0, 2.0 to 3.0)))

    @Test fun parseKeepsOnlyBarangaysWithANumber() {
        val m = BarangayNumbers.parse("""{"_note":"x","A":" +639171234567 ","B":"","C":"0917"}""")
        assertEquals(mapOf("A" to "+639171234567", "C" to "0917"), m)
    }

    @Test fun numberIsLookedUpFromThePositionOffline() {
        val m = mapOf("A" to "+63917")
        assertEquals("A" to "+63917", BarangayNumbers.numberFor(m, listOf(a, b), 1.0, 1.0))
        assertNull(BarangayNumbers.numberFor(m, listOf(a, b), 1.0, 4.0))    // in B, which has no number
        assertNull(BarangayNumbers.numberFor(m, listOf(a, b), 9.0, 9.0))    // outside every barangay
    }

    @Test fun theBundledFileNamesAllTenBarangays() {
        fun obj(file: String) = com.google.gson.JsonParser.parseString(java.io.File("src/main/assets/$file").readText()).asJsonObject
        val names = obj("barangay_numbers.json").keySet().filter { !it.startsWith("_") }.toSet()
        val barangays = obj("barangays.json").getAsJsonArray("areas").map { it.asJsonObject.get("name").asString }
        assertEquals(barangays.toSet(), names)
        assertEquals(10, names.size)
    }
}
