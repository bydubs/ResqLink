package com.rescuecircle.map

import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** What fetching one tile gave. */
sealed class TileFetch {
    class Ok(val bytes: ByteArray, val expiresAtMs: Long?) : TileFetch()
    /** The server has no such tile; skip it. */
    object Missing : TileFetch()
    /** Timeout or a server error: worth another try. */
    object Retry : TileFetch()
    /** The server told us to stop (HTTP 429 / 403): carry on and we risk being blocked. */
    object Refused : TileFetch()
}

data class TileProgress(val total: Int, val saved: Int, val alreadyHad: Int, val failed: Int) {
    val done: Int get() = saved + alreadyHad + failed
    val fraction: Float get() = if (total == 0) 1f else done.toFloat() / total
}

enum class DownloadOutcome {
    COMPLETED,
    /** The connection dropped; run again later — tiles already saved are skipped. */
    OFFLINE,
    /** The server refused us; stopped immediately. */
    REFUSED
}

/**
 * Saves a list of tiles to the offline cache, politely.
 *
 * Bulk downloading is something map tile servers dislike, so this goes out of its way to be
 * gentle: one tile at a time, never more often than [minIntervalMs] (2 a second by default),
 * a few spaced-out retries for a hiccup, and a hard stop the moment the server says no. Tiles
 * already saved are skipped, so a stopped download resumes where it left off.
 *
 * The network, the cache and time are passed in as functions so the behaviour can be unit-tested.
 */
class TileDownloader(
    private val has: (TileId) -> Boolean,
    private val fetch: (TileId) -> TileFetch,
    private val save: (TileId, ByteArray, expiresAtMs: Long) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val minIntervalMs: Long = 500L,
    private val maxRetries: Int = 2,
    private val retryDelayMs: Long = 2_000L,
    private val keepForMs: Long = 30L * 24 * 60 * 60_000L
) {
    /**
     * Downloads [tiles] ([total] of them, for progress). [isOnline] is checked before each request.
     * [onProgress] is called after every tile. Cancelling the coroutine stops it at the next tile.
     */
    suspend fun run(
        tiles: Sequence<TileId>,
        total: Int,
        isOnline: () -> Boolean,
        onProgress: (TileProgress) -> Unit
    ): DownloadOutcome {
        var saved = 0
        var had = 0
        var failed = 0
        var lastRequestAt = Long.MIN_VALUE / 2

        fun report() = onProgress(TileProgress(total, saved, had, failed))
        report()

        for (tile in tiles) {
            coroutineContext.ensureActive()
            if (has(tile)) { had++; report(); continue }
            if (!isOnline()) return DownloadOutcome.OFFLINE

            var attempt = 0
            while (true) {
                val wait = lastRequestAt + minIntervalMs - clock()
                if (wait > 0) pause(wait)
                coroutineContext.ensureActive()
                lastRequestAt = clock()

                when (val r = fetch(tile)) {
                    is TileFetch.Ok -> {
                        save(tile, r.bytes, r.expiresAtMs?.coerceAtLeast(clock() + keepForMs) ?: (clock() + keepForMs))
                        saved++
                    }
                    TileFetch.Missing -> failed++
                    TileFetch.Refused -> return DownloadOutcome.REFUSED
                    TileFetch.Retry -> {
                        if (attempt++ < maxRetries) {
                            if (!isOnline()) return DownloadOutcome.OFFLINE
                            pause(retryDelayMs * attempt)
                            continue
                        }
                        failed++
                    }
                }
                break
            }
            report()
        }
        return DownloadOutcome.COMPLETED
    }
}
