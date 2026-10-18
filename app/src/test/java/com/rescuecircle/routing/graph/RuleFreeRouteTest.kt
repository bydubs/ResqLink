package com.rescuecircle.routing.graph

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleFreeRouteTest {

    /** a → b is a one-way street (b → a is forbidden) with a long two-way detour a → c → b. */
    private fun oneWayWithDetour(): RoadGraph {
        val g = RoadGraph.Builder()
        val a = g.node(14.5000, 121.0000)
        val b = g.node(14.5000, 121.0020)
        val c = g.node(14.5030, 121.0010)
        g.road(b, a, oneWay = true)   // only b → a is allowed
        g.road(a, c).road(c, b)
        return g.build()
    }

    @Test fun twoWayOpensEveryOneWayStreetTheOtherWayWithoutDuplicates() {
        val g = oneWayWithDetour()
        val two = g.twoWay
        assertEquals(g.nodeCount, two.nodeCount)
        // b → a, a ↔ c, c ↔ b = 5 edges, plus the one reverse added for the one-way = 6
        assertEquals(5, g.edgeCount)
        assertEquals(6, two.edgeCount)
        assertEquals(two.edgeCount, two.twoWay.edgeCount)
    }

    @Test fun theRuleFreeRouteDrivesTheOneWayTheWrongWayInsteadOfTheDetour() = runBlocking {
        val g = oneWayWithDetour()
        val provider = LocalGraphRouteProvider { g }
        val legal = provider.route(14.5000, 121.0000, 14.5000, 121.0020)!!
        val free = provider.ruleFreeRoute(14.5000, 121.0000, 14.5000, 121.0020)!!
        assertEquals(3, legal.points.size)   // a → c → b
        assertEquals(2, free.points.size)    // a → b straight along the one-way
        assertTrue(free.distanceM < legal.distanceM)
        assertTrue(free.durationSec < legal.durationSec)
        assertEquals(LocalGraphRouteProvider.RULE_FREE_SOURCE, free.source)
    }

    @Test fun turnsCostNothingWhenTheRulesAreIgnored() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000)
        val j = b.node(14.500, 121.001)
        val left = b.node(14.501, 121.001)
        val right = b.node(14.499, 121.001)
        b.road(a, j).road(j, left).road(j, right)
        val g = b.build()
        val withTurn = AStar.shortestPath(g, a, left)!!
        val without = AStar.shortestPath(g, a, left, ignoreTurns = true)!!
        assertTrue(without.durationSec < withTurn.durationSec)
        assertEquals(without.distanceM / (RoadClass.kmh(RoadClass.RESIDENTIAL) / 3.6), without.durationSec, 0.5)
    }

    @Test fun outsideTheBundledMapThereIsNoRuleFreeRoute() = runBlocking {
        val provider = LocalGraphRouteProvider { oneWayWithDetour() }
        assertNull(provider.ruleFreeRoute(0.5, 0.5, 14.5, 121.0))
        assertNull(LocalGraphRouteProvider { null }.ruleFreeRoute(14.5, 121.0, 14.5, 121.002))
    }

    @Test fun theEmergencyRouteFallsBackToTheStraightLine() = runBlocking {
        val service = com.rescuecircle.routing.RoutingService(emptyList())
        val r = service.emergencyRoute(14.5, 121.0, 14.51, 121.01)
        assertEquals(2, r.points.size)
        assertNotNull(r.steps.firstOrNull())
    }
}
