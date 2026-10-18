package com.rescuecircle.routing.graph

import com.rescuecircle.utils.GeoUtils
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/**
 * Road class codes shared with the converter (`tools/build_road_graph.py`) and the on-disk format.
 * Speeds are deliberately modest, city-traffic figures: this graph has no live traffic, so
 * optimistic limits would give ETAs a responder learns not to trust.
 */
object RoadClass {
    const val MOTORWAY = 0
    const val TRUNK = 1
    const val PRIMARY = 2
    const val SECONDARY = 3
    const val TERTIARY = 4
    const val UNCLASSIFIED = 5
    const val RESIDENTIAL = 6
    const val LIVING_STREET = 7
    const val LINK = 8

    private val KMH = intArrayOf(60, 45, 40, 35, 30, 25, 20, 10, 25)

    /** Assumed travel speed on a road of class [code] (unknown codes are treated as residential). */
    fun kmh(code: Int): Int = KMH.getOrElse(code) { KMH[RESIDENTIAL] }
    val MAX_KMH: Int = KMH.max()
}

/** A point on a road: [fraction] (0..1) of the way along [edge] from its start, at ([lat], [lon]), [distM] from where it was asked for. */
class EdgeSnap(val edge: Int, val fraction: Double, val lat: Double, val lon: Double, val distM: Double)

/**
 * A directed road network in compressed-row form: node i's outgoing edges are
 * `edgeStart[i] until edgeStart[i + 1]`, each going to `edgeTo[e]` with road class `edgeClass[e]`.
 * Two-way streets are two edges; one-way streets only the permitted direction, so a route found
 * on it obeys the road rules (unlike the direct line).
 */
class RoadGraph(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val edgeStart: IntArray,
    val edgeTo: IntArray,
    val edgeClass: ByteArray
) {
    val nodeCount: Int get() = lat.size
    val edgeCount: Int get() = edgeTo.size

    init {
        require(lon.size == lat.size) { "lat/lon sizes differ" }
        require(edgeStart.size == lat.size + 1) { "edgeStart needs nodeCount + 1 entries" }
        require(edgeStart.last() == edgeTo.size && edgeClass.size == edgeTo.size) { "edge arrays disagree" }
    }

    /** Length in metres of each edge, from the endpoints' coordinates. */
    val edgeLengthM: FloatArray = FloatArray(edgeTo.size).also { len ->
        for (n in 0 until nodeCount) for (e in edgeStart[n] until edgeStart[n + 1]) {
            len[e] = GeoUtils.distanceMeters(lat[n], lon[n], lat[edgeTo[e]], lon[edgeTo[e]]).toFloat()
        }
    }

    /** The node each edge leaves from (the inverse of the compressed-row layout). */
    val edgeFrom: IntArray = IntArray(edgeTo.size).also { from ->
        for (n in 0 until nodeCount) for (e in edgeStart[n] until edgeStart[n + 1]) from[e] = n
    }

    /** Seconds to drive each edge at its road class's assumed speed, before any turn costs. */
    val edgeSeconds: FloatArray = FloatArray(edgeTo.size) { e ->
        (edgeLengthM[e] / (RoadClass.kmh(edgeClass[e].toInt()) / 3.6)).toFloat()
    }

    /** Compass bearing in degrees [0, 360) in which each edge leaves its start node. */
    val edgeBearing: FloatArray = FloatArray(edgeTo.size) { e ->
        val a = edgeFrom[e]
        val b = edgeTo[e]
        GeoUtils.bearingDegrees(lat[a], lon[a], lat[b], lon[b]).toFloat()
    }

    /**
     * The same roads with every one-way street also open the other way, for a route that is not
     * bound by traffic rules. Built on first use and kept: a graph is large, the copy only needed
     * for an emergency route.
     */
    val twoWay: RoadGraph by lazy {
        val b = Builder()
        for (n in 0 until nodeCount) b.node(lat[n], lon[n])
        val have = HashSet<Long>()
        for (e in 0 until edgeCount) have.add(edgeFrom[e].toLong() shl 32 or edgeTo[e].toLong())
        for (e in 0 until edgeCount) {
            b.edge(edgeFrom[e], edgeTo[e], edgeClass[e].toInt())
            if (have.add(edgeTo[e].toLong() shl 32 or edgeFrom[e].toLong())) b.edge(edgeTo[e], edgeFrom[e], edgeClass[e].toInt())
        }
        b.build()
    }

    // ── Nearest-node lookup ─────────────────────────────────────────────────

    private val grid: HashMap<Long, IntArray> by lazy {
        val cells = HashMap<Long, MutableList<Int>>()
        for (i in 0 until nodeCount) cells.getOrPut(cellKey(cellOf(lat[i]), cellOf(lon[i]))) { mutableListOf() }.add(i)
        HashMap<Long, IntArray>(cells.size * 2).also { out -> cells.forEach { (k, v) -> out[k] = v.toIntArray() } }
    }

    private fun cellOf(deg: Double): Int = floor(deg / CELL_DEG).toInt()
    private fun cellKey(ci: Int, cj: Int): Long = (ci.toLong() shl 32) xor (cj.toLong() and 0xffffffffL)

    /**
     * The node closest to ([lat], [lon]) within [maxM] metres, or null if none is that close
     * (the point is outside the area this graph covers).
     */
    fun nearestNode(lat: Double, lon: Double, maxM: Double): Int? {
        if (nodeCount == 0) return null
        val ci = cellOf(lat)
        val cj = cellOf(lon)
        val cellM = CELL_DEG * 111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.2)   // the narrower side
        val maxRing = (maxM / cellM).toInt() + 1
        var best = -1
        var bestD = Double.MAX_VALUE
        for (r in 0..maxRing) {
            for (di in -r..r) for (dj in -r..r) {
                if (max(Math.abs(di), Math.abs(dj)) != r) continue   // the ring's own cells only
                val nodes = grid[cellKey(ci + di, cj + dj)] ?: continue
                for (n in nodes) {
                    val d = GeoUtils.distanceMeters(lat, lon, this.lat[n], this.lon[n])
                    if (d < bestD) { bestD = d; best = n }
                }
            }
            // Anything in a farther ring is at least r whole cells away
            if (best >= 0 && bestD <= r * cellM) break
        }
        return if (best >= 0 && bestD <= maxM) best else null
    }

    /**
     * The road segment closest to ([lat], [lon]) within [maxM] metres, with the point on it that is
     * closest (a point *along* the road, not the nearest junction), or null if no road is that
     * near. Only the segment as stored is considered, so on a two-way street either direction's
     * edge may be returned; [reverseEdge] finds the other one.
     */
    fun nearestEdge(lat: Double, lon: Double, maxM: Double): EdgeSnap? {
        if (nodeCount == 0) return null
        val ci = cellOf(lat)
        val cj = cellOf(lon)
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        val cellM = CELL_DEG * 111_320.0 * cosLat
        val maxRing = (maxM / cellM).toInt() + 1
        var best: EdgeSnap? = null
        var bestRing = -1
        for (r in 0..maxRing) {
            // A segment can start in a cell one ring farther out than the point it passes closest to
            if (best != null && r > bestRing + 1) break
            for (di in -r..r) for (dj in -r..r) {
                if (max(Math.abs(di), Math.abs(dj)) != r) continue
                val nodes = grid[cellKey(ci + di, cj + dj)] ?: continue
                for (n in nodes) for (e in edgeStart[n] until edgeStart[n + 1]) {
                    val snap = project(e, lat, lon, cosLat)
                    if (best == null || snap.distM < best.distM) { best = snap; if (bestRing < 0) bestRing = r }
                }
            }
        }
        return best?.takeIf { it.distM <= maxM }
    }

    private fun project(e: Int, qLat: Double, qLon: Double, cosLat: Double): EdgeSnap {
        val a = edgeFrom[e]
        val b = edgeTo[e]
        // Flat metres around the query point: accurate enough over the few hundred metres involved
        val ax = (lon[a] - qLon) * 111_320.0 * cosLat; val ay = (lat[a] - qLat) * 110_574.0
        val bx = (lon[b] - qLon) * 111_320.0 * cosLat; val by = (lat[b] - qLat) * 110_574.0
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
        val px = ax + t * dx; val py = ay + t * dy
        return EdgeSnap(
            edge = e, fraction = t,
            lat = lat[a] + t * (lat[b] - lat[a]),
            lon = lon[a] + t * (lon[b] - lon[a]),
            distM = Math.sqrt(px * px + py * py)
        )
    }

    /** The edge running the opposite way along the same street as [e], or null on a one-way street. */
    fun reverseEdge(e: Int): Int? {
        val from = edgeFrom[e]
        val to = edgeTo[e]
        for (r in edgeStart[to] until edgeStart[to + 1]) if (edgeTo[r] == from) return r
        return null
    }

    // ── Building and saving ─────────────────────────────────────────────────

    /** Incremental construction, mostly for tests and the writer; real data comes from the converter. */
    class Builder {
        private val lats = ArrayList<Double>()
        private val lons = ArrayList<Double>()
        private val edges = ArrayList<Triple<Int, Int, Int>>()

        fun node(lat: Double, lon: Double): Int { lats.add(lat); lons.add(lon); return lats.size - 1 }

        fun edge(from: Int, to: Int, roadClass: Int = RoadClass.RESIDENTIAL): Builder {
            edges.add(Triple(from, to, roadClass)); return this
        }

        /** A road between [a] and [b]: both directions, or only a→b when [oneWay]. */
        fun road(a: Int, b: Int, roadClass: Int = RoadClass.RESIDENTIAL, oneWay: Boolean = false): Builder {
            edge(a, b, roadClass)
            if (!oneWay) edge(b, a, roadClass)
            return this
        }

        fun build(): RoadGraph {
            val n = lats.size
            val sorted = edges.sortedBy { it.first }
            val start = IntArray(n + 1)
            for (e in sorted) start[e.first + 1]++
            for (i in 0 until n) start[i + 1] += start[i]
            return RoadGraph(
                lats.toDoubleArray(), lons.toDoubleArray(), start,
                IntArray(sorted.size) { sorted[it].second },
                ByteArray(sorted.size) { sorted[it].third.toByte() }
            )
        }
    }

    companion object {
        /** ~220 m grid cells for the nearest-node lookup. */
        private const val CELL_DEG = 0.002
    }
}

/**
 * The compact `.rcg` file format, big-endian:
 * `"RCG1"`, nodeCount (int), edgeCount (int), nodeCount × latitude and longitude in microdegrees
 * (ints), nodeCount × out-degree (unsigned byte), then each node's edges in node order as
 * target (int) + road class (byte).
 */
object RoadGraphIO {
    private const val MAGIC = 0x52434731   // "RCG1"
    private const val E6 = 1_000_000.0

    fun read(bytes: ByteArray): RoadGraph {
        val buf = ByteBuffer.wrap(bytes)   // big-endian by default
        require(buf.int == MAGIC) { "Not a road graph file" }
        val n = buf.int
        val m = buf.int
        val lat = DoubleArray(n) { buf.int / E6 }
        val lon = DoubleArray(n) { buf.int / E6 }
        val start = IntArray(n + 1)
        for (i in 0 until n) start[i + 1] = start[i] + (buf.get().toInt() and 0xff)
        require(start[n] == m) { "Edge count does not match the out-degrees" }
        val to = IntArray(m)
        val cls = ByteArray(m)
        for (e in 0 until m) { to[e] = buf.int; cls[e] = buf.get() }
        return RoadGraph(lat, lon, start, to, cls)
    }

    fun write(graph: RoadGraph): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC); out.writeInt(graph.nodeCount); out.writeInt(graph.edgeCount)
            for (v in graph.lat) out.writeInt(Math.round(v * E6).toInt())
            for (v in graph.lon) out.writeInt(Math.round(v * E6).toInt())
            for (i in 0 until graph.nodeCount) {
                val deg = graph.edgeStart[i + 1] - graph.edgeStart[i]
                require(deg <= 255) { "Node $i has $deg outgoing edges; the format allows 255" }
                out.writeByte(deg)
            }
            for (e in 0 until graph.edgeCount) { out.writeInt(graph.edgeTo[e]); out.writeByte(graph.edgeClass[e].toInt()) }
        }
        return bytes.toByteArray()
    }
}
