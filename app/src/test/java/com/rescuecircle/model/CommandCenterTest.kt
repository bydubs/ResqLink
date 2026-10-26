package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandCenterTest {

    private fun report(type: String = "fire", lat: Double? = 14.52, lon: Double? = 121.05) =
        Report.fromMap("id", false, buildMap {
            put("type", type)
            lat?.let { put("latitude", it) }; lon?.let { put("longitude", it) }
        })

    private fun center(id: String, name: String, dept: String, lat: Double, lon: Double, admin: String? = null) =
        CommandCenter(id, name, dept, lat, lon, admin)

    @Test fun prefersTheDepartmentOverACloserCenter() {
        val police = center("a", "Police HQ", "Crime", 14.5201, 121.0501)
        val fire = center("b", "Fire Station", "Fire", 14.55, 121.08)
        assertEquals("Fire Station", CommandCenters.nearest(listOf(police, fire), report("fire"))?.name)
    }

    @Test fun fallsBackToAnyCenterWhenNoDepartmentMatches() {
        val police = center("a", "Police HQ", "Crime", 14.5201, 121.0501)
        assertEquals("Police HQ", CommandCenters.nearest(listOf(police), report("fire"))?.name)
    }

    @Test fun picksTheClosestOfSeveral() {
        val near = center("a", "Near", "Fire", 14.521, 121.051)
        val far = center("b", "Far", "Fire", 14.60, 121.10)
        assertEquals("Near", CommandCenters.nearest(listOf(far, near), report("fire"))?.name)
    }

    @Test fun nullWithoutCentersOrLocation() {
        assertNull(CommandCenters.nearest(emptyList(), report()))
        assertNull(CommandCenters.nearest(listOf(center("a", "X", "Fire", 14.5, 121.0)), report(lat = null, lon = null)))
    }

    @Test fun listsEachResponderOfTheSameNamedCenterOnce() {
        val a = center("a", "Station", "Fire", 14.521, 121.051, "Ana")
        val b = center("b", "station", "Fire", 14.522, 121.052, "Ben")
        val c = center("c", "Station", "Fire", 14.523, 121.053, "Ana")
        assertEquals(listOf("Ana", "Ben"), CommandCenters.nearest(listOf(a, b, c), report())?.responders)
    }

    @Test fun labelUsesMetresThenKilometres() {
        assertEquals("S · 500 m", NearestCenter("S", "Fire", 500.0, emptyList()).label)
        assertEquals("S · 1.5 km", NearestCenter("S", "Fire", 1500.0, emptyList()).label)
    }

    @Test fun mapRoundTripsAndRejectsBadDocuments() {
        val c = center("u", "Station", "Fire", 14.5, 121.0, "Ana")
        val back = CommandCenter.fromMap("u", c.toMap(1L))
        assertEquals(c, back)
        assertNull(CommandCenter.fromMap("u", mapOf("name" to " ", "latitude" to 1.0, "longitude" to 1.0)))
        assertNull(CommandCenter.fromMap("u", mapOf("name" to "X", "latitude" to 1.0)))
    }

    @Test fun areaOfAPointAndFilter() {
        val square = listOf(14.0 to 121.0, 14.0 to 122.0, 15.0 to 122.0, 15.0 to 121.0)
        val areas = listOf(AreaBorder("Taguig", listOf(square)))
        assertEquals("Taguig", Areas.nameOf(areas, 14.5, 121.5))
        assertEquals(Areas.OUTSIDE, Areas.nameOf(areas, 16.0, 121.5))
        assertTrue(Areas.matches(areas, null, report(lat = null, lon = null)))
        assertTrue(Areas.matches(areas, "Taguig", report(lat = 14.5, lon = 121.5)))
        assertTrue(!Areas.matches(areas, "Taguig", report(lat = null, lon = null)))
        assertTrue(!Areas.matches(areas, "Pateros", report(lat = 14.5, lon = 121.5)))
    }

    @Test fun theBarangayTheIncidentIsInAnswersBeforeACloserCenter() {
        val inside = listOf(14.5 to 121.0, 14.5 to 121.1, 14.6 to 121.1, 14.6 to 121.0)
        val barangays = listOf(AreaBorder("Aguho", listOf(inside)))
        val aguho = center("a", CommandCenters.barangayCenterName("Aguho"), "", 14.55, 121.05)
        val other = center("b", "Brgy. Tabacalera", "", 14.5201, 121.0501)
        val r = report("fire", lat = 14.52, lon = 121.05)
        assertEquals("Brgy. Aguho", CommandCenters.nearest(listOf(other, aguho), r, barangays)?.name)
        // nobody registered for Aguho: distance decides
        assertEquals("Brgy. Tabacalera", CommandCenters.nearest(listOf(other), r, barangays)?.name)
    }

    @Test fun centroidIsInsideASimpleArea() {
        val sq = AreaBorder("S", listOf(listOf(0.0 to 0.0, 0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0)))
        assertEquals(1.0 to 1.0, Areas.centroid(sq))
        assertNull(Areas.centroid(AreaBorder("E", emptyList())))
    }
}
