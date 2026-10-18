package com.rescuecircle.routing.graph

import com.rescuecircle.routing.ChainedTravelTimeProvider
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.routing.TravelTimeProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class LocalTravelTimesTest {

    // A line of 6 nodes ~111 m apart on a secondary road, plus a one-way spur and an island
    private fun graph(): RoadGraph {
        val b = RoadGraph.Builder()
        val line = (0..5).map { b.node(14.500 + it * 0.001, 121.000) }
        for (i in 0 until 5) b.road(line[i], line[i + 1], RoadClass.SECONDARY)
        val spur = b.node(14.500, 121.001)
        b.road(spur, line[0], oneWay = true)          // can leave the spur, can't get onto it
        b.node(14.600, 121.100)                       // island: no edges
        return b.build()
    }

    // ── TravelTimes.from ────────────────────────────────────────────────────

    @Test fun timesMatchOneAStarPerTarget() {
        val g = graph()
        val t = TravelTimes.from(g, 0, intArrayOf(1, 3, 5))
        for ((i, target) in intArrayOf(1, 3, 5).withIndex()) {
            assertEquals(AStar.shortestPath(g, 0, target)!!.durationSec, t[i]!!, 1e-6)
        }
    }

    @Test fun sourceToItselfIsZero() {
        assertEquals(0.0, TravelTimes.from(graph(), 2, intArrayOf(2))[0]!!, 0.0)
    }

    @Test fun unreachableTargetsAreNull() {
        val g = graph()
        val t = TravelTimes.from(g, 0, intArrayOf(5, 6, 7))   // line end, the spur (one-way into the line), the island
        assertNotNull(t[0])
        assertNull(t[1])
        assertNull(t[2])
    }

    @Test fun targetsGivenTwiceAndInAnyOrderAreAnsweredInPlace() {
        val t = TravelTimes.from(graph(), 0, intArrayOf(4, 1, 4))
        assertEquals(t[0]!!, t[2]!!, 0.0)
        assertTrue(t[1]!! < t[0]!!)
    }

    @Test fun noTargetsGivesAnEmptyAnswer() {
        assertEquals(0, TravelTimes.from(graph(), 0, intArrayOf()).size)
    }

    @Test fun matchesAStarOnRandomGraphsIncludingOneWays() {
        val rnd = Random(11)
        repeat(10) {
            val b = RoadGraph.Builder()
            val n = 50
            repeat(n) { b.node(14.50 + rnd.nextDouble() * 0.02, 121.00 + rnd.nextDouble() * 0.02) }
            repeat(120) {
                val u = rnd.nextInt(n); val v = rnd.nextInt(n)
                if (u != v) b.road(u, v, rnd.nextInt(0, 9), oneWay = rnd.nextInt(3) == 0)
            }
            val g = b.build()
            val source = rnd.nextInt(n)
            val targets = IntArray(12) { rnd.nextInt(n) }
            val many = TravelTimes.from(g, source, targets)
            for (i in targets.indices) {
                val single = AStar.shortestPath(g, source, targets[i])?.durationSec
                if (single == null) assertNull(many[i]) else assertEquals(single, many[i]!!, 1e-6)
            }
        }
    }

    // ── LocalGraphTravelTimeProvider ────────────────────────────────────────

    @Test fun providerGivesSecondsPerDestinationInOrder() = runBlocking {
        val p = LocalGraphTravelTimeProvider { graph() }
        val r = p.durationsFrom(14.500, 121.000, listOf(14.503 to 121.0, 14.501 to 121.0))!!
        assertEquals(2, r.size)
        assertTrue(r[0]!! > r[1]!!)   // 3 hops vs 1 hop
    }

    @Test fun destinationOutsideTheMapIsNullButTheRestStillAnswer() = runBlocking {
        val p = LocalGraphTravelTimeProvider { graph() }
        val r = p.durationsFrom(14.500, 121.0, listOf(14.501 to 121.0, 14.9 to 121.5))!!
        assertNotNull(r[0])
        assertNull(r[1])
    }

    @Test fun responderOutsideTheMapMeansNoAnswerAtAll() = runBlocking {
        assertNull(LocalGraphTravelTimeProvider { graph() }.durationsFrom(14.9, 121.5, listOf(14.501 to 121.0)))
    }

    @Test fun missingGraphMeansNoAnswer() = runBlocking {
        assertNull(LocalGraphTravelTimeProvider { null }.durationsFrom(14.5, 121.0, listOf(14.501 to 121.0)))
    }

    @Test fun twoDestinationsAMetreApartGetAlmostTheSameTime() = runBlocking {
        val r = LocalGraphTravelTimeProvider { graph() }
            .durationsFrom(14.500, 121.0, listOf(14.50301 to 121.0, 14.50299 to 121.0))!!
        assertEquals(r[0]!!, r[1]!!, 1.0)
    }

    // ── ChainedTravelTimeProvider ───────────────────────────────────────────

    private class Fixed(val result: List<Double?>?) : TravelTimeProvider {
        var calls = 0
        override suspend fun durationsFrom(fromLat: Double, fromLon: Double, destinations: List<Pair<Double, Double>>): List<Double?>? {
            calls++; return result
        }
    }

    @Test fun chainUsesTheFirstProviderThatAnswers() = runBlocking {
        val first = Fixed(null); val second = Fixed(listOf(60.0)); val third = Fixed(listOf(1.0))
        val r = ChainedTravelTimeProvider(listOf(first, second, third)).durationsFrom(14.5, 121.0, listOf(14.6 to 121.1))
        assertEquals(listOf(60.0), r)
        assertEquals(0, third.calls)
    }

    @Test fun chainDoesNotRetryUnreachableEntriesElsewhere() = runBlocking {
        val first = Fixed(listOf(60.0, null)); val second = Fixed(listOf(1.0, 2.0))
        val r = ChainedTravelTimeProvider(listOf(first, second)).durationsFrom(14.5, 121.0, listOf(14.6 to 121.1, 14.7 to 121.2))
        assertEquals(listOf(60.0, null), r)
        assertEquals(0, second.calls)
    }

    @Test fun chainOfNothingAnswersNull() = runBlocking {
        assertNull(ChainedTravelTimeProvider(emptyList()).durationsFrom(14.5, 121.0, listOf(14.6 to 121.1)))
    }

    @Test fun serviceFallsBackToTheLocalMapWhenOnlineTimesAreDown() = runBlocking {
        val service = RoutingService(emptyList(), travelTimes = ChainedTravelTimeProvider(listOf(
            Fixed(null), LocalGraphTravelTimeProvider { graph() })))
        val r = service.travelTimesFrom(14.500, 121.0, listOf(14.9 to 121.5, 14.502 to 121.0))!!
        assertNull(r[0])        // outside the map
        assertNotNull(r[1])
    }

    // ── On the real bundled graph ───────────────────────────────────────────

    private val bundled: RoadGraph? by lazy {
        listOf("src/main/assets/road_graph/taguig.rcg", "app/src/main/assets/road_graph/taguig.rcg")
            .map { File(it) }.firstOrNull { it.exists() }?.let { RoadGraphIO.read(it.readBytes()) }
    }

    @Test fun twentyFiveIncidentsAreRankedQuicklyOnTheRealMap() = runBlocking {
        val g = bundled ?: return@runBlocking
        val rnd = Random(5)
        val incidents = List(25) { val n = rnd.nextInt(g.nodeCount); g.lat[n] to g.lon[n] }
        val began = System.nanoTime()
        val r = LocalGraphTravelTimeProvider { g }.durationsFrom(14.5505, 121.0513, incidents)!!
        val ms = (System.nanoTime() - began) / 1_000_000
        assertEquals(25, r.size)
        assertTrue("every incident on the connected map is reachable", r.all { it != null && it >= 0.0 })
        assertTrue("took $ms ms", ms < 3_000)
        // spot check against a single A* search
        val start = g.nearestEdge(14.5505, 121.0513, 500.0)!!
        val goal = g.nearestEdge(incidents[0].first, incidents[0].second, 500.0)!!
        assertEquals(AStar.shortestPath(g, start, goal)!!.durationSec, r[0]!!, 1e-6)
        for (i in 1 until 5) {   // and a few more
            val g2 = g.nearestEdge(incidents[i].first, incidents[i].second, 500.0)!!
            assertEquals(AStar.shortestPath(g, start, g2)!!.durationSec, r[i]!!, 1e-6)
        }
    }

    @Test fun chainReportsWhetherTheAnsweringProviderIsApproximate() = runBlocking {
        fun stub(approx: Boolean, answers: Boolean) = object : TravelTimeProvider {
            override val lastAnswerApproximate = approx
            override suspend fun durationsFrom(fromLat: Double, fromLon: Double, destinations: List<Pair<Double, Double>>) =
                if (answers) destinations.map { 1.0 } else null
        }
        val online = stub(approx = false, answers = true)
        val offline = stub(approx = true, answers = true)
        val down = stub(approx = false, answers = false)

        val live = ChainedTravelTimeProvider(listOf(online, offline))
        live.durationsFrom(14.5, 121.0, listOf(14.6 to 121.1))
        assertFalse(live.lastAnswerApproximate)

        val fallback = ChainedTravelTimeProvider(listOf(down, offline))
        fallback.durationsFrom(14.5, 121.0, listOf(14.6 to 121.1))
        assertTrue(fallback.lastAnswerApproximate)
        assertTrue(LocalGraphTravelTimeProvider { null }.lastAnswerApproximate)
    }
}
