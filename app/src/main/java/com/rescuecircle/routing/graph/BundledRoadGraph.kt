package com.rescuecircle.routing.graph

import android.content.Context
import android.util.Log

/**
 * The road graph shipped in the APK (`assets/road_graph/taguig.rcg`, built by
 * `tools/build_road_graph.py` for the area the offline map tiles cover). Loaded once, on first
 * use, and kept for the life of the process.
 */
object BundledRoadGraph {
    private const val ASSET = "road_graph/taguig.rcg"

    @Volatile private var graph: RoadGraph? = null
    @Volatile private var failed = false

    /** The graph if it has already been loaded, else null; never reads the asset, so it is safe on the main thread. */
    fun peek(): RoadGraph? = graph

    /** The graph, or null if the asset is missing or unreadable (the local router then just says "no route"). */
    fun get(context: Context): RoadGraph? {
        graph?.let { return it }
        if (failed) return null
        synchronized(this) {
            graph?.let { return it }
            if (failed) return null
            return try {
                context.applicationContext.assets.open(ASSET).use { RoadGraphIO.read(it.readBytes()) }
                    .also { graph = it }
            } catch (e: Exception) {
                Log.w("RoadGraph", "Could not load $ASSET: ${e.message}")
                failed = true
                null
            }
        }
    }
}
