package com.rescuecircle.routing.graph

import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.RouteProvider
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.PriorityQueue
import kotlin.random.Random

class RoadGraphTest {

    /** Plain Dijkstra over edges on the same costs (driving time plus turns), as an independent check on A*. */
    private fun dijkstraSeconds(g: RoadGraph, from: Int, to: Int): Double? {
        if (from == to) return 0.0
        val dist = DoubleArray(g.edgeCount) { Double.POSITIVE_INFINITY }
        val q = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        for (e in g.edgeStart[from] until g.edgeStart[from + 1]) {
            dist[e] = g.edgeSeconds[e].toDouble()
            q.add(dist[e] to e)
        }
        while (q.isNotEmpty()) {
            val (d, e) = q.remove()
            if (d > dist[e]) continue
            val n = g.edgeTo[e]
            if (n == to) return d
            for (next in g.edgeStart[n] until g.edgeStart[n + 1]) {
                val nd = d + TurnCost.seconds(g, e, next) + g.edgeSeconds[next]
                if (nd < dist[next]) { dist[next] = nd; q.add(nd to next) }
            }
        }
        return null
    }

    // ── A* on small hand-made graphs ────────────────────────────────────────

    @Test fun findsTheOnlyPath() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val c = b.node(14.501, 121.000); val d = b.node(14.502, 121.000)
        b.road(a, c).road(c, d)
        val path = AStar.shortestPath(b.build(), a, d)!!
        assertArrayEquals(intArrayOf(a, c, d), path.nodes)
        assertEquals(GeoUtils.distanceMeters(14.5, 121.0, 14.502, 121.0), path.distanceM, 0.5)
    }

    @Test fun startEqualsGoalIsAZeroLengthPath() {
        val b = RoadGraph.Builder(); val a = b.node(14.5, 121.0)
        val path = AStar.shortestPath(b.build(), a, a)!!
        assertEquals(0.0, path.distanceM, 0.0)
        assertEquals(0.0, path.durationSec, 0.0)
    }

    @Test fun unreachableGoalIsNull() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val c = b.node(14.501, 121.000); val island = b.node(14.600, 121.100)
        b.road(a, c)
        assertNull(AStar.shortestPath(b.build(), a, island))
    }

    @Test fun prefersTheQuickerRoadOverTheShorterOne() {
        // A → B directly on a slow living street (~111 m at 10 km/h = 40 s), or via a detour on a
        // primary road (3 × ~111 m = 333 m at 40 km/h = 30 s): the detour is faster.
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val bb = b.node(14.501, 121.000)
        val x = b.node(14.500, 121.001); val y = b.node(14.501, 121.001)
        b.road(a, bb, RoadClass.LIVING_STREET)
        b.road(a, x, RoadClass.PRIMARY).road(x, y, RoadClass.PRIMARY).road(y, bb, RoadClass.PRIMARY)
        val path = AStar.shortestPath(b.build(), a, bb)!!
        assertArrayEquals(intArrayOf(a, x, y, bb), path.nodes)
    }

    @Test fun respectsOneWayStreets() {
        // Direct a→b is one-way b→a only, so going a→b must use the two-way loop around
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val bb = b.node(14.501, 121.000)
        val x = b.node(14.500, 121.001); val y = b.node(14.501, 121.001)
        b.road(bb, a, oneWay = true)   // only bb -> a
        b.road(a, x).road(x, y).road(y, bb)
        assertArrayEquals(intArrayOf(a, x, y, bb), AStar.shortestPath(b.build(), a, bb)!!.nodes)
        assertArrayEquals(intArrayOf(bb, a), AStar.shortestPath(b.build(), bb, a)!!.nodes)
    }

    @Test fun oneWayWithNoWayAroundIsUnreachable() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val c = b.node(14.501, 121.000)
        b.road(c, a, oneWay = true)
        assertNull(AStar.shortestPath(b.build(), a, c))
    }

    @Test fun durationUsesTheRoadClassSpeed() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500, 121.000); val c = b.node(14.501, 121.000)
        b.road(a, c, RoadClass.PRIMARY)
        val path = AStar.shortestPath(b.build(), a, c)!!
        assertEquals(path.distanceM / (RoadClass.kmh(RoadClass.PRIMARY) / 3.6), path.durationSec, 0.5)
    }

    // ── A* is optimal: matches Dijkstra on random graphs ────────────────────

    @Test fun matchesDijkstraOnRandomGraphs() {
        val rnd = Random(42)
        repeat(20) {
            val b = RoadGraph.Builder()
            val n = 60
            repeat(n) { b.node(14.50 + rnd.nextDouble() * 0.02, 121.00 + rnd.nextDouble() * 0.02) }
            repeat(150) {
                val u = rnd.nextInt(n); val v = rnd.nextInt(n)
                if (u != v) b.road(u, v, rnd.nextInt(0, 9), oneWay = rnd.nextInt(4) == 0)
            }
            val g = b.build()
            repeat(10) {
                val s = rnd.nextInt(n); val t = rnd.nextInt(n)
                val expected = dijkstraSeconds(g, s, t)
                val actual = AStar.shortestPath(g, s, t)
                if (expected == null) assertNull(actual)
                else assertEquals(expected, actual!!.durationSec, 1e-6)
            }
        }
    }

    // ── Nearest node ────────────────────────────────────────────────────────

    @Test fun nearestNodeMatchesBruteForce() {
        val rnd = Random(7)
        val b = RoadGraph.Builder()
        repeat(500) { b.node(14.49 + rnd.nextDouble() * 0.09, 121.03 + rnd.nextDouble() * 0.09) }
        val g = b.build()
        repeat(200) {
            val lat = 14.49 + rnd.nextDouble() * 0.09
            val lon = 121.03 + rnd.nextDouble() * 0.09
            val brute = (0 until g.nodeCount).minByOrNull { GeoUtils.distanceMeters(lat, lon, g.lat[it], g.lon[it]) }!!
            val dBrute = GeoUtils.distanceMeters(lat, lon, g.lat[brute], g.lon[brute])
            assertEquals(dBrute, GeoUtils.distanceMeters(lat, lon, g.lat[g.nearestNode(lat, lon, 20_000.0)!!], g.lon[g.nearestNode(lat, lon, 20_000.0)!!]), 1e-6)
        }
    }

    @Test fun nearestNodeIsNullBeyondTheMaximum() {
        val b = RoadGraph.Builder(); b.node(14.500, 121.000)
        val g = b.build()
        assertNotNull(g.nearestNode(14.5003, 121.000, 100.0))   // ~33 m
        assertNull(g.nearestNode(14.510, 121.000, 100.0))        // ~1.1 km
    }

    @Test fun nearestNodeOfAnEmptyGraphIsNull() {
        assertNull(RoadGraph.Builder().build().nearestNode(14.5, 121.0, 1000.0))
    }

    // ── File format ─────────────────────────────────────────────────────────

    @Test fun graphSurvivesAWriteAndReadBack() {
        val b = RoadGraph.Builder()
        val a = b.node(14.500123, 121.000456); val c = b.node(14.501, 121.002); val d = b.node(14.503, 121.001)
        b.road(a, c, RoadClass.PRIMARY, name = "Bonifacio Drive").road(c, d, RoadClass.SERVICE, oneWay = true)
        val original = b.build()
        val copy = RoadGraphIO.read(RoadGraphIO.write(original))
        assertEquals("Bonifacio Drive", copy.nameOf(0))
        assertEquals("Bonifacio Drive", copy.nameOf(1))
        assertEquals(null, copy.nameOf(2))
        assertEquals(RoadClass.SERVICE, copy.edgeClass[2].toInt())
        assertEquals(original.nodeCount, copy.nodeCount)
        assertEquals(original.edgeCount, copy.edgeCount)
        assertArrayEquals(original.edgeTo, copy.edgeTo)
        assertArrayEquals(original.edgeClass, copy.edgeClass)
        assertEquals(original.lat[0], copy.lat[0], 1e-6)
        assertEquals(original.lon[2], copy.lon[2], 1e-6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAFileThatIsNotAGraph() {
        RoadGraphIO.read(ByteArray(64))
    }

    // ── LocalGraphRouteProvider and the service chain ───────────────────────

    private fun smallGraph(): RoadGraph {
        val b = RoadGraph.Builder()
        val ids = (0..5).map { b.node(14.500 + it * 0.001, 121.000) }
        for (i in 0 until 5) b.road(ids[i], ids[i + 1], RoadClass.SECONDARY)
        return b.build()
    }

    @Test fun providerReturnsAFlaggedRoadRoute() = runBlocking {
        val r = LocalGraphRouteProvider { smallGraph() }.route(14.5001, 121.0, 14.5049, 121.0)!!
        assertEquals(LocalGraphRouteProvider.SOURCE, r.source)
        assertEquals(6, r.points.size)
        // Starts and ends on the road at the asked-for spots, not at the nearest junctions
        assertEquals(14.5001 to 121.0, r.points.first())
        assertEquals(14.5049 to 121.0, r.points.last())
        assertTrue(r.distanceM > 520.0 && r.distanceM < 540.0 && r.durationSec > 0.0)
    }

    @Test fun providerSaysNoRouteOutsideTheMap() = runBlocking {
        assertNull(LocalGraphRouteProvider { smallGraph() }.route(14.6, 121.1, 14.5049, 121.0))
        assertNull(LocalGraphRouteProvider { smallGraph() }.route(14.5001, 121.0, 14.7, 121.3))
    }

    @Test fun providerSaysNoRouteWhenTheGraphIsMissing() = runBlocking {
        assertNull(LocalGraphRouteProvider { null }.route(14.5001, 121.0, 14.5049, 121.0))
    }

    private class Down : RouteProvider {
        override val name = "down"
        override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? = null
    }

    @Test fun serviceUsesTheLocalMapWhenOnlineRoutersAreDown() = runBlocking {
        val service = RoutingService(listOf(Down(), Down(), LocalGraphRouteProvider { smallGraph() }))
        val r = service.getRoute(14.5001, 121.0, 14.5049, 121.0)!!
        assertEquals(LocalGraphRouteProvider.SOURCE, r.source)
        assertEquals(14.5001 to 121.0, r.points.first())      // ends joined to the real A and B
        assertEquals(14.5049 to 121.0, r.points.last())
    }

    @Test fun serviceStillPrefersAnOnlineRouter() = runBlocking {
        val online = object : RouteProvider {
            override val name = "ors"
            override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) =
                RouteResult(listOf(fromLat to fromLon, toLat to toLon), 1.0, 1.0, emptyList())
        }
        val r = RoutingService(listOf(online, LocalGraphRouteProvider { smallGraph() }))
            .getRoute(14.5001, 121.0, 14.5049, 121.0)!!
        assertEquals("ors", r.source)
    }

    // ── The real bundled graph ──────────────────────────────────────────────

    private val bundled: RoadGraph? by lazy {
        listOf("src/main/assets/road_graph/taguig.rcg", "app/src/main/assets/road_graph/taguig.rcg")
            .map { File(it) }.firstOrNull { it.exists() }?.let { RoadGraphIO.read(it.readBytes()) }
    }

    @Test fun bundledGraphIsPresentAndSane() {
        val g = bundled
        assertNotNull("taguig.rcg not found — run tools/build_road_graph.py", g)
        g!!
        assertTrue(g.nodeCount > 10_000)
        assertTrue(g.edgeCount > g.nodeCount)
        assertTrue((0 until g.edgeCount).all { g.edgeTo[it] in 0 until g.nodeCount })
        assertTrue((0 until g.nodeCount).all { g.lat[it] in 14.46..14.59 && g.lon[it] in 121.01..121.13 })
    }

    @Test fun anyTwoNodesOfTheBundledGraphAreConnected() {
        val g = bundled ?: return
        val rnd = Random(1)
        repeat(15) {
            val s = rnd.nextInt(g.nodeCount); val t = rnd.nextInt(g.nodeCount)
            assertNotNull("no path $s -> $t", AStar.shortestPath(g, s, t))
        }
    }

    @Test fun astarMatchesDijkstraOnTheBundledGraph() {
        val g = bundled ?: return
        val rnd = Random(2)
        repeat(8) {
            val s = rnd.nextInt(g.nodeCount); val t = rnd.nextInt(g.nodeCount)
            assertEquals(dijkstraSeconds(g, s, t)!!, AStar.shortestPath(g, s, t)!!.durationSec, 1e-6)
        }
    }

    @Test fun realTripIsPlausible() {
        val g = bundled ?: return
        // BGC High Street to Taguig City Hall area
        val (aLat, aLon) = 14.5505 to 121.0513
        val (bLat, bLon) = 14.5176 to 121.0509
        val start = g.nearestNode(aLat, aLon, 500.0)
        val goal = g.nearestNode(bLat, bLon, 500.0)
        assertNotNull(start); assertNotNull(goal)
        val began = System.nanoTime()
        val path = AStar.shortestPath(g, start!!, goal!!)!!
        val ms = (System.nanoTime() - began) / 1_000_000
        val straight = GeoUtils.distanceMeters(aLat, aLon, bLat, bLon)
        assertTrue("route ${path.distanceM} vs straight $straight", path.distanceM in straight..straight * 2.0)
        val kmh = path.distanceM / path.durationSec * 3.6
        assertTrue("average speed $kmh km/h", kmh in 10.0..60.0)
        assertTrue("took $ms ms", ms < 3_000)
    }

    @Test fun pointsOutsideTheCoveredAreaGetNoLocalRoute() = runBlocking {
        val g = bundled ?: return@runBlocking
        assertFalse(LocalGraphRouteProvider { g }.route(14.5505, 121.0513, 14.2, 121.0)?.points?.isNotEmpty() ?: false)
    }
}
