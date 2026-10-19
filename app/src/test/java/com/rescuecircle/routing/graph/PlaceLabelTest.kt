package com.rescuecircle.routing.graph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceLabelTest {

    private fun graph(): RoadGraph {
        val b = RoadGraph.Builder()
        val a = b.node(14.5000, 121.0000)
        val c = b.node(14.5000, 121.0020)
        val d = b.node(14.5020, 121.0020)
        b.road(a, c, name = "Lawton Avenue", city = "Taguig")
        b.road(c, d, city = "Pateros")   // a road without a name
        return b.build()
    }

    @Test fun namesTheNearestStreetAndItsCity() {
        assertEquals("Lawton Avenue, Taguig", PlaceLabel.of(graph(), 14.50003, 121.0010))
    }

    @Test fun aRoadWithoutANameGivesJustTheCity() {
        assertEquals("Pateros", PlaceLabel.of(graph(), 14.5010, 121.00203))
    }

    @Test fun nothingIsNamedWhenNoRoadIsNear() {
        assertNull(PlaceLabel.of(graph(), 14.6, 121.1))
    }

    @Test fun cityAndNameSurviveWritingAndReadingTheFile() {
        val copy = RoadGraphIO.read(RoadGraphIO.write(graph()))
        assertEquals("Lawton Avenue, Taguig", PlaceLabel.of(copy, 14.50003, 121.0010))
    }

    @Test fun aStoredAddressWinsButCoordinatesAreReplaced() {
        assertEquals("Rizal Ave, Taguig", PlaceLabel.forAddress("Rizal Ave, Taguig", 14.5, 121.0))
        assertEquals("14.5000, 121.0000", PlaceLabel.forAddress("14.50000, 121.00000", 14.5, 121.0))   // older reports; map not loaded here
        assertEquals("Location unavailable", PlaceLabel.forAddress(null, 0.0, 0.0))
        assertEquals("Unknown", PlaceLabel.forAddress("Unknown", null, null))
    }

    @Test fun theBundledMapNamesTaguigStreets() {
        val file = listOf("src/main/assets/road_graph/taguig.rcg", "app/src/main/assets/road_graph/taguig.rcg")
            .map { java.io.File(it) }.firstOrNull { it.exists() } ?: return
        val g = RoadGraphIO.read(file.readBytes())
        val label = PlaceLabel.of(g, 14.5503, 121.0510)   // Bonifacio Global City
        println("BGC label: $label")
        assertEquals(true, label?.endsWith("Taguig"))
    }
}
