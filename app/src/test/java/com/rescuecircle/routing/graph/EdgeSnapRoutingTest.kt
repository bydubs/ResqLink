package com.rescuecircle.routing.graph

import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeSnapRoutingTest {

    /** One long two-way street, junction to junction 1 km, with a short side street at each end. */
    private fun longStreet(): RoadGraph {
        val b = RoadGraph.Builder()
        val west = b.node(14.5000, 121.000)
        val east = b.node(14.5000, 121.009)    // ~970 m east
        val northW = b.node(14.5010, 121.000)
        val northE = b.node(14.5010, 121.009)
        b.road(west, east, RoadClass.SECONDARY).road(west, northW).road(east, northE)
        return b.build()
    }

    @Test fun aPointOnTheMiddleOfALongStreetSnapsAlongTheStreetNotToAJunction() {
        val g = longStreet()
        val s = g.nearestEdge(14.50003, 121.0045, 500.0)!!
        assertEquals(0.5, s.fraction, 0.02)
        assertEquals(121.0045, s.lon, 0.0002)
        assertTrue("snapped ${s.distM} m away", s.distM < 6.0)
        // the nearest junction is ~490 m away
        assertTrue(GeoUtils.distanceMeters(14.50003, 121.0045, g.lat[g.edgeTo[s.edge]], g.lon[g.edgeTo[s.edge]]) > 400.0)
    }

    @Test fun nothingNearbyIsNoSnap() {
        assertNull(longStreet().nearestEdge(14.6, 121.1, 500.0))
    }

    @Test fun aRouteBetweenTwoPointsOnTheSameStreetIsJustTheStretchBetweenThem() = runBlocking {
        val provider = LocalGraphRouteProvider { longStreet() }
        val r = provider.route(14.5000, 121.0020, 14.5000, 121.0060)!!
        val straightM = GeoUtils.distanceMeters(14.5000, 121.0020, 14.5000, 121.0060)
        assertEquals(straightM, r.distanceM, 5.0)    // 440 m, not a trip via the junctions
        assertEquals(2, r.points.size)
    }

    @Test fun theRouteLeavesInTheDirectionOfTheDestinationFromMidStreet() = runBlocking {
        val provider = LocalGraphRouteProvider { longStreet() }
        // from mid-street to the north end of the east side street: east, then north
        val r = provider.route(14.5000, 121.0045, 14.5010, 121.009)!!
        val expected = GeoUtils.distanceMeters(14.5000, 121.0045, 14.5000, 121.009) +
            GeoUtils.distanceMeters(14.5000, 121.009, 14.5010, 121.009)
        assertEquals(expected, r.distanceM, 8.0)
        assertEquals(14.5000 to 121.0045, r.points.first())
    }

    @Test fun aOneWayStreetOnlyLeavesTheSpotForward() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000)
        val c = b.node(14.500, 121.002)
        b.road(a, c, oneWay = true)
        val g = b.build()
        val start = g.nearestEdge(14.500, 121.001, 100.0)!!
        val goalBehind = g.nearestEdge(14.500, 121.0005, 100.0)!!
        assertNull(AStar.shortestPath(g, start, goalBehind))   // behind us on a one-way: unreachable
        val goalAhead = g.nearestEdge(14.500, 121.0015, 100.0)!!
        assertNotNull(AStar.shortestPath(g, start, goalAhead))
    }
}
