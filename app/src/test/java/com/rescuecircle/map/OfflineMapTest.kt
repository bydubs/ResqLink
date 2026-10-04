package com.rescuecircle.map

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMapTest {

    // ── Tile maths ──────────────────────────────────────────────────────────

    @Test fun worldIsOneTileAtZoomZero() {
        assertEquals(0, TileMath.tileX(10.0, 0)); assertEquals(0, TileMath.tileY(10.0, 0))
    }

    @Test fun knownTilesMatchTheSlippyMapScheme() {
        // London, a standard worked example: z10 -> x 511, y 340
        assertEquals(511, TileMath.tileX(-0.1278, 10)); assertEquals(340, TileMath.tileY(51.5074, 10))
        // The corners of the four z1 tiles
        assertEquals(1, TileMath.tileX(1.0, 1)); assertEquals(1, TileMath.tileY(-1.0, 1))
        assertEquals(0, TileMath.tileX(-1.0, 1)); assertEquals(0, TileMath.tileY(1.0, 1))
    }

    @Test fun manilaTileMatchesAnIndependentCalculation() {
        // Worked out separately with the textbook formula (Python), not with this code
        assertEquals(27396, TileMath.tileX(120.9842, 15))
        assertEquals(15040, TileMath.tileY(14.5995, 15))
    }

    @Test fun outOfRangeInputIsClampedNotCrashing() {
        assertEquals(0, TileMath.tileX(-200.0, 5)); assertEquals(31, TileMath.tileX(200.0, 5))
        assertEquals(0, TileMath.tileY(89.9, 5)); assertEquals(31, TileMath.tileY(-89.9, 5))
    }

    @Test fun rangeGrowsFourfoldPerZoomLevelRoughly() {
        val b = OfflineRegion.BOUNDS
        val ratio = TileMath.count(b, 15).toDouble() / TileMath.count(b, 14)
        assertTrue("ratio $ratio", ratio in 3.0..5.0)
    }

    @Test fun countMatchesTheEnumeratedTiles() {
        val b = GeoBounds(14.50, 14.60, 120.95, 121.05)
        assertEquals(TileMath.count(b, 12, 15), TileMath.tiles(b, 12, 15).count())
        assertEquals(TileMath.tiles(b, 12, 15).toSet().size, TileMath.tiles(b, 12, 15).count())   // no tile twice
    }

    @Test fun lowZoomsComeFirst() {
        val zooms = TileMath.tiles(GeoBounds(14.50, 14.60, 120.95, 121.05), 12, 14).map { it.z }.toList()
        assertEquals(zooms.sorted(), zooms)
    }

    @Test fun everyEnumeratedTileIntersectsTheBounds() {
        val b = GeoBounds(14.50, 14.60, 120.95, 121.05)
        val corner = TileMath.tiles(b, 15, 15).first()
        assertEquals(TileMath.tileX(b.west, 15), corner.x)
    }

    // ── The Metro Manila region ─────────────────────────────────────────────

    @Test fun regionCoversTheCitiesTheAppIsUsedIn() {
        val b = OfflineRegion.BOUNDS
        listOf(14.5995 to 120.9842, 14.5580 to 121.0650, 14.5505 to 121.0513, 14.6760 to 121.0437)   // Manila, Taguig, BGC, Quezon City
            .forEach { (lat, lon) -> assertTrue("$lat,$lon", lat in b.south..b.north && lon in b.west..b.east) }
    }

    @Test fun standardDetailIsAModestDownloadAndDetailedIsBigger() {
        val standard = OfflineRegion.tileCount(OfflineRegion.Detail.STANDARD)
        val detailed = OfflineRegion.tileCount(OfflineRegion.Detail.DETAILED)
        assertTrue("standard $standard", standard in 500..3_000)
        assertTrue("detailed $detailed", detailed in 3 * standard..6 * standard)
        assertTrue(OfflineRegion.estimatedBytes(OfflineRegion.Detail.STANDARD) < 60_000_000L)
    }

    // ── The downloader ──────────────────────────────────────────────────────

    private val tiles = listOf(TileId(12, 1, 1), TileId(12, 1, 2), TileId(12, 2, 1), TileId(12, 2, 2))

    private class World(val results: MutableMap<TileId, MutableList<TileFetch>> = HashMap()) {
        var now = 1_000_000L
        val saved = LinkedHashMap<TileId, Long>()          // tile -> expiry
        val fetches = mutableListOf<Pair<TileId, Long>>()  // tile, time of request
        val pauses = mutableListOf<Long>()
        var online = true
        val ok get() = TileFetch.Ok(ByteArray(10), null)

        val downloader = TileDownloader(
            has = { it in saved },
            fetch = { t ->
                fetches += t to now
                results[t]?.let { l -> if (l.size > 1) l.removeAt(0) else l[0] } ?: TileFetch.Ok(ByteArray(10), null)
            },
            save = { t, _, exp -> saved[t] = exp },
            clock = { now },
            pause = { ms -> pauses += ms; now += ms }
        )
        fun run(list: List<TileId>, progress: MutableList<TileProgress> = mutableListOf()) = runBlocking {
            downloader.run(list.asSequence(), list.size, { online }) { progress += it }
        }
    }

    @Test fun downloadsEveryTileAndSavesIt() {
        val w = World()
        assertEquals(DownloadOutcome.COMPLETED, w.run(tiles))
        assertEquals(tiles.toSet(), w.saved.keys)
    }

    @Test fun neverRequestsMoreOftenThanTheInterval() {
        val w = World(); w.run(tiles)
        assertTrue(w.fetches.zipWithNext().all { (a, b) -> b.second - a.second >= 500 })
        assertEquals(4, w.fetches.size)
    }

    @Test fun skipsTilesAlreadySavedSoADownloadResumes() {
        val w = World()
        w.saved[tiles[0]] = 1L; w.saved[tiles[1]] = 1L
        val progress = mutableListOf<TileProgress>()
        w.run(tiles, progress)
        assertEquals(listOf(tiles[2], tiles[3]), w.fetches.map { it.first })
        assertEquals(TileProgress(4, saved = 2, alreadyHad = 2, failed = 0), progress.last())
    }

    @Test fun stopsAtOnceWhenTheServerRefuses() {
        val w = World(mutableMapOf(tiles[1] to mutableListOf<TileFetch>(TileFetch.Refused)))
        assertEquals(DownloadOutcome.REFUSED, w.run(tiles))
        assertEquals(2, w.fetches.size)            // tile 0 fine, tile 1 refused, nothing after
        assertFalse(tiles[2] in w.saved)
    }

    @Test fun retriesAHiccupWithGrowingPauses() {
        val w = World(mutableMapOf(tiles[0] to mutableListOf(TileFetch.Retry, TileFetch.Retry, w0Ok())))
        assertEquals(DownloadOutcome.COMPLETED, w.run(tiles.take(1)))
        assertEquals(3, w.fetches.size)
        assertTrue(tiles[0] in w.saved)
        assertTrue(w.pauses.contains(2_000L) && w.pauses.contains(4_000L))
    }

    private fun w0Ok() = TileFetch.Ok(ByteArray(10), null)

    @Test fun givesUpOnATileAfterTheRetriesAndMovesOn() {
        val w = World(mutableMapOf(tiles[0] to mutableListOf<TileFetch>(TileFetch.Retry)))
        val progress = mutableListOf<TileProgress>()
        assertEquals(DownloadOutcome.COMPLETED, w.run(tiles, progress))
        assertFalse(tiles[0] in w.saved)
        assertEquals(1 + 2, w.fetches.count { it.first == tiles[0] })     // first try + 2 retries
        assertEquals(TileProgress(4, saved = 3, alreadyHad = 0, failed = 1), progress.last())
    }

    @Test fun aMissingTileIsCountedAndSkipped() {
        val w = World(mutableMapOf(tiles[2] to mutableListOf<TileFetch>(TileFetch.Missing)))
        val progress = mutableListOf<TileProgress>()
        w.run(tiles, progress)
        assertEquals(1, progress.last().failed)
        assertEquals(1, w.fetches.count { it.first == tiles[2] })        // not retried
    }

    @Test fun losingTheConnectionPausesTheDownloadWithoutLosingProgress() {
        val w = World()
        val progress = mutableListOf<TileProgress>()
        val outcome = runBlocking {
            w.downloader.run(tiles.asSequence(), tiles.size, { w.fetches.size < 2 }) { progress += it }
        }
        assertEquals(DownloadOutcome.OFFLINE, outcome)
        assertEquals(2, w.saved.size)
        // …and running again later finishes the rest
        assertEquals(DownloadOutcome.COMPLETED, w.run(tiles))
        assertEquals(tiles.toSet(), w.saved.keys)
        assertEquals(4, w.fetches.size)                                  // nothing fetched twice
    }

    @Test fun savedTilesAreKeptForAtLeastAMonthOrTheServersExpiryIfLater() {
        val w = World(mutableMapOf(
            tiles[0] to mutableListOf<TileFetch>(TileFetch.Ok(ByteArray(1), w0Expiry(1_000L))),
            tiles[1] to mutableListOf<TileFetch>(TileFetch.Ok(ByteArray(1), w0Expiry(999_999_999_999L)))
        ))
        w.run(tiles.take(2))
        val month = 30L * 24 * 60 * 60_000L
        assertTrue(w.saved[tiles[0]]!! >= w.now + month - 5_000)
        assertEquals(999_999_999_999L, w.saved[tiles[1]])
    }

    private fun w0Expiry(ms: Long) = ms

    @Test fun progressReachesTheTotalAndAnEmptyListIsDone() {
        val w = World()
        val progress = mutableListOf<TileProgress>()
        w.run(tiles, progress)
        assertEquals(1f, progress.last().fraction, 0f)
        assertEquals(1f, TileProgress(0, 0, 0, 0).fraction, 0f)
    }

    @Test fun cancellingStopsAtTheNextTile() = runBlocking {
        val w = World()
        lateinit var job: Job
        job = launch(start = CoroutineStart.LAZY) {
            w.downloader.run(tiles.asSequence(), tiles.size, { true }) { p -> if (p.done == 1) job.cancel() }
        }
        job.start(); job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, w.saved.size)          // the first tile was saved, then it stopped
    }
}
