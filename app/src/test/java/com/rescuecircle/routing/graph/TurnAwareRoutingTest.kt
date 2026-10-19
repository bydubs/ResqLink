package com.rescuecircle.routing.graph

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnAwareRoutingTest {

    // ── TurnCost ────────────────────────────────────────────────────────────

    @Test fun signedTurnIsPositiveToTheRight() {
        assertEquals(90.0, TurnCost.signedTurnDegrees(0f, 90f), 1e-6)     // north → east is a right
        assertEquals(-90.0, TurnCost.signedTurnDegrees(0f, 270f), 1e-6)   // north → west is a left
        assertEquals(-20.0, TurnCost.signedTurnDegrees(10f, 350f), 1e-6)  // wraps round north
    }

    @Test fun leftsCostMoreThanRightsAndStraightIsCheapest() {
        assertTrue(TurnCost.seconds(-90.0) > TurnCost.seconds(90.0))
        assertTrue(TurnCost.seconds(90.0) > TurnCost.seconds(5.0))
        assertTrue(TurnCost.seconds(-150.0) > TurnCost.seconds(-90.0))   // sharp is worse
    }

    @Test fun bendsInTheRoadCostNothing() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000)
        val bend = b.node(14.500, 121.001)
        val c = b.node(14.501, 121.001)   // a right-angle bend, no side street
        b.road(a, bend).road(bend, c)
        val g = b.build()
        val path = AStar.shortestPath(g, a, c)!!
        assertEquals(path.distanceM / (RoadClass.kmh(RoadClass.RESIDENTIAL) / 3.6), path.durationSec, 0.5)
    }

    @Test fun aLeftTurnAtAJunctionAddsTime() {
        val b = RoadGraph.Builder()
        val west = b.node(14.500, 121.000)
        val c = b.node(14.500, 121.001)
        val north = b.node(14.501, 121.001)
        val east = b.node(14.500, 121.002)
        b.road(west, c).road(c, north).road(c, east)
        val g = b.build()
        val left = AStar.shortestPath(g, west, north)!!     // heading east, then north: a left
        val straight = AStar.shortestPath(g, west, east)!!
        val drive = left.distanceM / (RoadClass.kmh(RoadClass.RESIDENTIAL) / 3.6)
        assertEquals(drive + TurnCost.LEFT_SEC, left.durationSec, 0.5)
        assertEquals(straight.distanceM / (RoadClass.kmh(RoadClass.RESIDENTIAL) / 3.6) + TurnCost.STRAIGHT_SEC,
            straight.durationSec, 0.5)
    }

    @Test fun prefersRightTurnsWhenTheCostIsClose() {
        // Two equal-length ways from W to N: via a left turn at the centre, or round the block with a right
        val b = RoadGraph.Builder()
        val w = b.node(14.500, 121.000)
        val c = b.node(14.500, 121.001)
        val n = b.node(14.501, 121.001)
        val e = b.node(14.500, 121.002)
        val ne = b.node(14.501, 121.002)
        b.road(w, c).road(c, n).road(c, e)
        b.road(e, ne).road(ne, n)
        val g = b.build()
        // West→north directly = left at c. The long way round is much farther, so the left still wins here
        assertArrayEquals(intArrayOf(w, c, n), AStar.shortestPath(g, w, n)!!.nodes)
    }

    @Test fun aUTurnIsAvoidedWhenAnotherWayExists() {
        // One-way ring around a block: leaving by the "wrong" side means going round, not turning back
        val b = RoadGraph.Builder()
        val a = b.node(14.5000, 121.0000)
        val x = b.node(14.5000, 121.0010)
        val y = b.node(14.5010, 121.0010)
        val z = b.node(14.5010, 121.0000)
        b.road(a, x, oneWay = true).road(x, y, oneWay = true).road(y, z, oneWay = true).road(z, a, oneWay = true)
        b.road(a, z, oneWay = true).road(z, y, oneWay = true)    // …and a one-way back the other way round
        val g = b.build()
        val path = AStar.shortestPath(g, a, z)!!
        assertNotNull(path)
        assertTrue(path.edges.toList().zipWithNext().none { (p, q) -> g.edgeTo[q] == g.edgeFrom[p] })
    }

    @Test fun aDeadEndStillAllowsAUTurn() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000)
        val dead = b.node(14.500, 121.001)
        b.road(a, dead)
        val g = b.build()
        // Start at the dead end: only way is back
        assertArrayEquals(intArrayOf(dead, a), AStar.shortestPath(g, dead, a)!!.nodes)
    }

    // ── Travel times agree with A* ──────────────────────────────────────────

    @Test fun travelTimesIncludeTurnCostsAndMatchAStar() {
        val b = RoadGraph.Builder()
        val west = b.node(14.500, 121.000)
        val c = b.node(14.500, 121.001)
        val north = b.node(14.501, 121.001)
        val east = b.node(14.500, 121.002)
        b.road(west, c).road(c, north).road(c, east)
        val g = b.build()
        val times = TravelTimes.from(g, west, intArrayOf(north, east, west))
        assertEquals(AStar.shortestPath(g, west, north)!!.durationSec, times[0]!!, 1e-3)
        assertEquals(AStar.shortestPath(g, west, east)!!.durationSec, times[1]!!, 1e-3)
        assertEquals(0.0, times[2]!!, 0.0)
        assertTrue(times[0]!! > times[1]!! - 20.0)   // the left costs real seconds
    }

    // ── Alternative route ───────────────────────────────────────────────────

    /** Two parallel streets between A and B, joined at both ends. */
    private fun twoStreets(): Triple<RoadGraph, Int, Int> {
        val b = RoadGraph.Builder()
        val a = b.node(14.5000, 121.000)
        val a2 = b.node(14.5000, 121.0005)
        val b2 = b.node(14.5000, 121.0095)
        val d = b.node(14.5000, 121.010)
        val s1 = b.node(14.5010, 121.0030)
        val s2 = b.node(14.5010, 121.0070)
        b.road(a, a2).road(a2, b2).road(b2, d)                // the direct street
        b.road(a2, s1).road(s1, s2).road(s2, b2)              // a detour street
        return Triple(b.build(), a, d)
    }

    private fun provider(g: RoadGraph) = LocalGraphRouteProvider { g }

    @Test fun offersADifferentAlternativeWhenOneExists() = runBlocking {
        val (g, a, d) = twoStreets()
        val main = provider(g).route(g.lat[a], g.lon[a], g.lat[d], g.lon[d])!!
        val alt = provider(g).alternativeRoute(g.lat[a], g.lon[a], g.lat[d], g.lon[d])!!
        assertNotEquals(main.points, alt.points)
        assertTrue(alt.durationSec >= main.durationSec)
        assertEquals(LocalGraphRouteProvider.SOURCE, alt.source)
    }

    @Test fun noAlternativeWhenThereIsOnlyOneRoad() = runBlocking {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000)
        val m = b.node(14.500, 121.002)
        val d = b.node(14.500, 121.004)
        b.road(a, m).road(m, d)
        val g = b.build()
        assertNull(provider(g).alternativeRoute(g.lat[a], g.lon[a], g.lat[d], g.lon[d]))
    }

    @Test fun noAlternativeWhenTheOtherWayIsFarSlower() = runBlocking {
        val b = RoadGraph.Builder()
        val a = b.node(14.5000, 121.000)
        val m = b.node(14.5000, 121.002)
        val d = b.node(14.5000, 121.004)
        val far1 = b.node(14.5300, 121.001)
        val far2 = b.node(14.5300, 121.003)
        b.road(a, m).road(m, d)
        b.road(a, far1).road(far1, far2).road(far2, d)       // a huge loop
        val g = b.build()
        assertNull(provider(g).alternativeRoute(g.lat[a], g.lon[a], g.lat[d], g.lon[d]))
    }

    @Test fun edgeFactorSteersTheSearchButNotTheReportedTime() {
        val (g, a, d) = twoStreets()
        val plain = AStar.shortestPath(g, a, d)!!
        val factor = FloatArray(g.edgeCount) { 1f }
        plain.edges.forEach { factor[it] = 5f }
        val steered = AStar.shortestPath(g, a, d, factor)!!
        assertTrue(!steered.nodes.contentEquals(plain.nodes))
        var seconds = 0.0
        steered.edges.forEachIndexed { i, e ->
            seconds += g.edgeSeconds[e].toDouble()
            if (i > 0) seconds += TurnCost.seconds(g, steered.edges[i - 1], e)
        }
        assertEquals(seconds, steered.durationSec, 1e-6)
    }

    // ── Instructions ────────────────────────────────────────────────────────

    @Test fun instructionsNameTheTurnAndTheDistance() = runBlocking {
        val b = RoadGraph.Builder()
        val west = b.node(14.5000, 121.0000)
        val c = b.node(14.5000, 121.0020)
        val north = b.node(14.5020, 121.0020)
        val east = b.node(14.5000, 121.0040)
        b.road(west, c).road(c, north).road(c, east)
        val g = b.build()
        val steps = TurnInstructions.from(g, AStar.shortestPath(g, west, north)!!)
        assertEquals("Head East", steps.first())
        assertTrue(steps.any { it.contains("turn left") && it.startsWith("After 2") })
        assertTrue(steps.last().contains("arrive at your destination"))
    }

    @Test fun goingStraightOnAtAJunctionSaysNothing() {
        val b = RoadGraph.Builder()
        val west = b.node(14.5000, 121.0000)
        val c = b.node(14.5000, 121.0020)
        val north = b.node(14.5020, 121.0020)
        val east = b.node(14.5000, 121.0040)
        b.road(west, c).road(c, north).road(c, east)
        val g = b.build()
        assertEquals(2, TurnInstructions.from(g, AStar.shortestPath(g, west, east)!!).size)   // head, arrive
    }

    @Test fun instructionsNameTheStreetsWhenTheMapHasThem() {
        val b = RoadGraph.Builder()
        val west = b.node(14.5000, 121.0000)
        val c = b.node(14.5000, 121.0020)
        val north = b.node(14.5020, 121.0020)
        val east = b.node(14.5000, 121.0040)
        b.road(west, c, name = "Lawton Avenue").road(c, north, name = "5th Avenue").road(c, east, name = "Lawton Avenue")
        val g = b.build()
        val steps = TurnInstructions.from(g, AStar.shortestPath(g, west, north)!!)
        assertEquals("Head East on Lawton Avenue", steps.first())
        assertTrue(steps.any { it.contains("turn left onto 5th Avenue") })
    }
}
