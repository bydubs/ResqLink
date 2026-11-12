package com.rescuecircle.service

import com.rescuecircle.model.LocationModel
import com.rescuecircle.model.LocationUpdate
import com.rescuecircle.repository.LocationRepository
import com.rescuecircle.service.DeviceAlertLogic.GpsAction
import com.rescuecircle.utils.OfflineAlertPolicy
import com.rescuecircle.utils.RetryBackoff
import com.rescuecircle.utils.SmsHelper.DeviceAlert
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class ServiceLogicTest {

    private val scope = CoroutineScope(Dispatchers.Unconfined)

    // ═══ QueueFlusher ═══════════════════════════════════════════════════════

    private class Sink : FlushStatusSink {
        var failedAt: Long? = null
        var clearedCount = 0
        override fun failed(retryAtMs: Long) { failedAt = retryAtMs }
        override fun cleared() { clearedCount++; failedAt = null }
    }

    private inner class FlushHarness {
        var pending = true
        var online = true
        var clock = 1_000_000L
        var calls = 0
        var results: MutableList<Any> = mutableListOf(1 to 0)       // a Pair (success) or an Exception (failure), consumed in order
        var gate: CompletableDeferred<Unit>? = null                 // makes an upload wait until released
        val sink = Sink()
        var changed = 0
        val synced = mutableListOf<Pair<Int, Int>>()
        val delayed = mutableListOf<Pair<Runnable, Long>>()
        val removed = mutableListOf<Runnable>()

        val flusher = QueueFlusher(
            scope = scope,
            hasPending = { pending },
            upload = {
                calls++
                gate?.await()
                val r = if (results.size > 1) results.removeAt(0) else results[0]
                if (r is Exception) throw r
                @Suppress("UNCHECKED_CAST") (r as Pair<Int, Int>)
            },
            isOnline = { online },
            post = { it() },
            postDelayed = { r, ms -> delayed += r to ms },
            removeCallbacks = { removed += it },
            sink = sink,
            onChanged = { changed++ },
            onSynced = { s, r -> synced += s to r },
            clock = { clock },
            backoff = RetryBackoff(baseMs = 5_000, maxMs = 300_000)
        )
    }

    @Test fun nothingQueuedMeansNoUploadAndAClearedState() {
        val h = FlushHarness().apply { pending = false }
        h.flusher.requestFlush()
        assertEquals(0, h.calls)
        assertEquals(1, h.sink.clearedCount)
    }

    @Test fun aSuccessfulFlushReportsWhatWasSynced() {
        val h = FlushHarness()
        h.flusher.requestFlush()
        assertEquals(1, h.calls)
        assertEquals(listOf(1 to 0), h.synced)
        assertTrue(h.delayed.isEmpty())
        assertEquals(1, h.sink.clearedCount)
    }

    @Test fun anEmptyFlushDoesNotAnnounceAnything() {
        val h = FlushHarness().apply { results = mutableListOf(0 to 0) }
        h.flusher.requestFlush()
        assertTrue(h.synced.isEmpty())
    }

    @Test fun aFailureWhileOnlineSchedulesARetryAndRecordsIt() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("firestore down")) }
        h.flusher.requestFlush()
        assertEquals(1, h.delayed.size)
        assertEquals(5_000L, h.delayed[0].second)
        assertEquals(h.clock + 5_000, h.sink.failedAt)
    }

    @Test fun retryDelaysGrowWithEachFailureAndResetAfterASuccess() {
        val h = FlushHarness().apply {
            results = mutableListOf(RuntimeException("x"), RuntimeException("x"), RuntimeException("x"), 2 to 1, RuntimeException("x"))
        }
        h.flusher.requestFlush()
        repeat(2) { h.delayed.last().first.run() }                  // each retry fails again
        assertEquals(listOf(5_000L, 10_000L, 20_000L), h.delayed.map { it.second })
        h.delayed.last().first.run()                                // the fourth upload succeeds
        assertEquals(listOf(2 to 1), h.synced)
        h.pending = true; h.flusher.requestFlush()                  // a later failure starts from the base delay again
        assertEquals(5_000L, h.delayed.last().second)
    }

    @Test fun theRetryRunsTheUploadAgain() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x"), 1 to 0) }
        h.flusher.requestFlush()
        h.delayed.single().first.run()
        assertEquals(2, h.calls)
        assertEquals(listOf(1 to 0), h.synced)
        assertEquals(null, h.sink.failedAt)
    }

    @Test fun aFailureWhileOfflineSchedulesNoRetry() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x")); online = false }
        h.flusher.requestFlush()
        assertTrue(h.delayed.isEmpty())                             // the connection coming back will trigger it
    }

    @Test fun aRetryThatFindsTheConnectionGoneDoesNothing() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x")) }
        h.flusher.requestFlush()
        h.online = false
        h.delayed.single().first.run()
        assertEquals(1, h.calls)
    }

    @Test fun losingTheConnectionCancelsTheRetryAndClearsTheFailure() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x")) }
        h.flusher.requestFlush()
        val retry = h.delayed.single().first
        h.flusher.connectionLost()
        assertEquals(listOf(retry), h.removed)
        assertNull(h.sink.failedAt)
    }

    @Test fun cancelRemovesAPendingRetry() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x")) }
        h.flusher.requestFlush()
        h.flusher.cancel()
        assertEquals(1, h.removed.size)
    }

    @Test fun aNewRequestCancelsAPendingRetryBecauseItIsTryingNow() {
        val h = FlushHarness().apply { results = mutableListOf(RuntimeException("x"), 1 to 0) }
        h.flusher.requestFlush()
        h.flusher.requestFlush()
        assertEquals(1, h.removed.size)
        assertEquals(2, h.calls)
    }

    @Test fun somethingQueuedDuringAFlushIsSentRightAfter() {
        val h = FlushHarness().apply { gate = CompletableDeferred() }
        h.flusher.requestFlush()                                    // upload starts and waits
        h.flusher.requestFlush()                                    // an SOS is queued meanwhile
        assertEquals(1, h.calls)                                    // never two at once
        h.gate!!.complete(Unit)
        assertEquals(2, h.calls)                                    // the second round went out
    }

    @Test fun twoRequestsDuringAFlushStillMakeOnlyOneExtraRound() {
        val h = FlushHarness().apply { gate = CompletableDeferred() }
        h.flusher.requestFlush(); h.flusher.requestFlush(); h.flusher.requestFlush()
        h.gate!!.complete(Unit)
        assertEquals(2, h.calls)
    }

    @Test fun anExtraRoundIsNotStartedAfterAFailureTheRetryTimerHandlesIt() {
        val h = FlushHarness().apply { gate = CompletableDeferred(); results = mutableListOf(RuntimeException("x")) }
        h.flusher.requestFlush(); h.flusher.requestFlush()
        h.gate!!.complete(Unit)
        assertEquals(1, h.calls)
        assertEquals(1, h.delayed.size)
    }

    @Test fun everyStateChangeIsAnnouncedToTheScreens() {
        val h = FlushHarness()
        h.flusher.requestFlush()
        assertTrue("started and ended: ${h.changed}", h.changed >= 2)
    }

    // ═══ LocationUploader ═══════════════════════════════════════════════════

    private class Writes : LocationRepository {
        val live = mutableListOf<LocationUpdate>()
        val history = mutableListOf<LocationUpdate>()
        var failLive = false
        override suspend fun saveLiveLocation(update: LocationUpdate) { if (failLive) throw RuntimeException("denied"); live += update }
        override suspend fun appendHistory(update: LocationUpdate) { history += update }
    }

    private fun fix(lat: Double, lon: Double = 121.0, acc: Float = 8f, t: Long) = LocationModel(lat, lon, acc, t)

    private fun uploader(w: Writes, uid: String? = "u1") =
        LocationUploader(w, scope, userId = { uid }, userName = { "Juan" }, placeName = { _, _ -> "Rizal Ave" })

    @Test fun theFirstFixWritesBothTheLivePinAndTheTrail() {
        val w = Writes(); uploader(w).onFix(fix(14.5, t = 1_000))
        assertEquals(1, w.live.size); assertEquals(1, w.history.size)
    }

    @Test fun theWrittenRecordHasEverythingResponderNeed() {
        val w = Writes(); uploader(w).onFix(fix(14.5, acc = 12.5f, t = 1_000))
        val u = w.live.single()
        assertEquals(LocationUpdate("u1", "Juan", 14.5, 121.0, 12.5, "Rizal Ave", 1_000), u)
    }

    @Test fun aFixThatBarelyMovedAndIsRecentWritesNothing() {
        val w = Writes(); val up = uploader(w)
        up.onFix(fix(14.5, t = 1_000))
        up.onFix(fix(14.50003, t = 6_000))                          // ~3 m, 5 s later
        assertEquals(1, w.live.size); assertEquals(1, w.history.size)
    }

    @Test fun movingTenMetresUpdatesThePinButTheTrailNeedsTwentyFive() {
        val w = Writes(); val up = uploader(w)
        up.onFix(fix(14.5, t = 1_000))
        up.onFix(fix(14.5002, t = 6_000))                           // ~22 m: pin yes, trail no
        assertEquals(2, w.live.size); assertEquals(1, w.history.size)
        up.onFix(fix(14.5004, t = 11_000))                          // ~44 m from the last trail point
        assertEquals(2, w.history.size)
    }

    @Test fun aMinuteWithoutMovingStillRefreshesThePin() {
        val w = Writes(); val up = uploader(w)
        up.onFix(fix(14.5, t = 1_000))
        up.onFix(fix(14.5, t = 1_000 + LocationUploader.LIVE_MAX_INTERVAL_MS))
        assertEquals(2, w.live.size); assertEquals(1, w.history.size)
        up.onFix(fix(14.5, t = 1_000 + LocationUploader.HISTORY_MAX_INTERVAL_MS))
        assertEquals(2, w.history.size)
    }

    @Test fun aPoorAccuracyFixUpdatesThePinButNeverTheTrail() {
        val w = Writes(); uploader(w).onFix(fix(14.5, acc = 80f, t = 1_000))
        assertEquals(1, w.live.size); assertTrue(w.history.isEmpty())
    }

    @Test fun nothingIsWrittenWhenNobodyIsSignedIn() {
        val w = Writes(); uploader(w, uid = null).onFix(fix(14.5, t = 1_000))
        assertTrue(w.live.isEmpty() && w.history.isEmpty())
    }

    @Test fun aRejectedWriteDoesNotStopLaterOnes() {
        val w = Writes().apply { failLive = true }; val up = uploader(w)
        up.onFix(fix(14.5, t = 1_000))
        w.failLive = false
        up.onFix(fix(14.5005, t = 6_000))
        assertEquals(1, w.live.size)
    }

    @Test fun manyThreadsReportingAtOnceAreHandledOneAtATime() {
        val w = Writes(); val up = uploader(w)
        val workers = (0 until 6).map { t -> thread { repeat(20) { i -> up.onFix(fix(14.5 + (t * 20 + i) * 0.001, t = 1_000L + t * 20 + i)) } } }
        workers.forEach { it.join() }
        assertTrue(w.live.isNotEmpty())
    }

    // ═══ DeviceAlertLogic ═══════════════════════════════════════════════════

    private val t0 = 1_000_000L
    private val grace = OfflineAlertPolicy.DEFAULT_GRACE_MS

    @Test fun beingOfflineLongEnoughSendsOneAlert() {
        val a = DeviceAlertLogic()
        assertTrue(a.networkLost(t0, offline = true))
        assertNull(a.graceElapsed(t0 + grace - 1, offline = true, gpsOn = true))        // too soon
        assertEquals(DeviceAlert.NO_INTERNET, a.graceElapsed(t0 + grace + 1, offline = true, gpsOn = true))
        assertNull(a.graceElapsed(t0 + grace + 5_000, offline = true, gpsOn = true))     // once per outage
    }

    @Test fun losingJustOneOfTwoNetworksStartsNothing() {
        val a = DeviceAlertLogic()
        assertFalse(a.networkLost(t0, offline = false))
        assertNull(a.graceElapsed(t0 + grace + 1, offline = false, gpsOn = true))
    }

    @Test fun aShortOutageSendsNothing() {
        val a = DeviceAlertLogic()
        a.networkLost(t0, true)
        a.networkAvailable(t0 + 20_000)
        assertNull(a.graceElapsed(t0 + grace + 1, offline = false, gpsOn = true))
    }

    @Test fun aSecondOutageGetsItsOwnAlert() {
        val a = DeviceAlertLogic()
        a.networkLost(t0, true); a.graceElapsed(t0 + grace + 1, true, true)
        a.networkAvailable(t0 + 200_000)
        a.networkLost(t0 + 300_000, true)
        assertEquals(DeviceAlert.NO_INTERNET, a.graceElapsed(t0 + 300_000 + grace + 1, true, true))
    }

    @Test fun offlineWithGpsOffToSaysBothAreOffAndRemembersIt() {
        val a = DeviceAlertLogic()
        a.networkLost(t0, true)
        assertEquals(DeviceAlert.NO_GPS_NO_INTERNET, a.graceElapsed(t0 + grace + 1, true, gpsOn = false))
        // GPS being switched off again later in the same outage doesn't repeat it
        assertEquals(GpsAction.NONE, a.gpsChanged(wasOn = false, isOn = false, offline = true))
    }

    @Test fun switchingGpsOffWhileOnlineTextsAndRaisesAnSos() {
        assertEquals(GpsAction.GPS_OFF_SMS_AND_SOS, DeviceAlertLogic().gpsChanged(wasOn = true, isOn = false, offline = false))
    }

    @Test fun switchingGpsOffWhileOfflineSendsTheCombinedAlertOnce() {
        val a = DeviceAlertLogic()
        assertEquals(GpsAction.NO_GPS_NO_INTERNET_ALERT, a.gpsChanged(true, false, offline = true))
        assertEquals(GpsAction.NONE, a.gpsChanged(true, false, offline = true))          // flickering off again: no repeat
    }

    @Test fun gpsComingBackReArmsTheCombinedAlert() {
        val a = DeviceAlertLogic()
        a.gpsChanged(true, false, true)
        assertEquals(GpsAction.NONE, a.gpsChanged(false, true, true))                    // back on: nothing to send
        assertEquals(GpsAction.NO_GPS_NO_INTERNET_ALERT, a.gpsChanged(true, false, true))
    }

    @Test fun theConnectionComingBackReArmsTheCombinedAlertToo() {
        val a = DeviceAlertLogic()
        a.gpsChanged(true, false, true)
        a.networkAvailable(t0)
        assertEquals(GpsAction.NO_GPS_NO_INTERNET_ALERT, a.gpsChanged(true, false, true))
    }

    @Test fun gpsStayingOnOrAlreadyOffIsNotAChange() {
        val a = DeviceAlertLogic()
        assertEquals(GpsAction.NONE, a.gpsChanged(true, true, false))
        assertEquals(GpsAction.NONE, a.gpsChanged(false, false, false))
    }

    // ═══ ServiceStatusText ══════════════════════════════════════════════════

    @Test fun notificationTextFollowsGpsAndNetwork() {
        assertEquals("A-GPS Mode: 8m", ServiceStatusText.of(true, true, 8.4f, 0))
        assertEquals("GPS Mode: ---m", ServiceStatusText.of(true, false, null, 0))
        assertEquals("SMS Fallback Mode Activated", ServiceStatusText.of(false, false, 8f, 0))
        assertEquals("GPS Disabled - Network Only", ServiceStatusText.of(false, true, 8f, 0))
    }

    @Test fun notificationMentionsUnsentItems() {
        assertEquals("A-GPS Mode: 8m · 2 unsent", ServiceStatusText.of(true, true, 8f, 2))
    }

    // ═══ BestLocationResolver ═══════════════════════════════════════════════

    private val now = 1_000_000L
    private fun fix(lat: Double, ageMs: Long) = LocationModel(lat, 121.0, 5f, now - ageMs)
    private val fresh1 = fix(14.1, 5_000)
    private val fresh2 = fix(14.2, 20_000)
    private val old1 = fix(14.3, 10 * 60_000)    // 10 minutes old
    private val old2 = fix(14.4, 5 * 60_000)     // 5 minutes old
    private val gps = fix(14.9, 0)

    private fun resolver(mem: LocationModel? = null, saved: LocationModel? = null, os: LocationModel? = null,
                         active: LocationModel? = null, log: MutableList<String> = mutableListOf(),
                         osThrows: Boolean = false, waits: MutableList<Long> = mutableListOf()) =
        BestLocationResolver(
            inMemory = { log += "mem"; mem }, saved = { log += "saved"; saved },
            osCached = { log += "os"; if (osThrows) throw RuntimeException("no play services"); os },
            activeRequest = { w -> log += "active"; waits += w; active },
            clock = { now }
        )

    @Test fun aFreshFixIsUsedAtOnceAndNothingElseIsTried() {
        val log = mutableListOf<String>()
        assertEquals(fresh1, runBlocking { resolver(fresh1, fresh2, old1, gps, log).resolve() })
        assertEquals(listOf("mem", "saved"), log)
    }

    @Test fun theFreshestOfTheLocalFixesWins() {
        assertEquals(fresh1, runBlocking { resolver(fresh2, fresh1).resolve() })
    }

    @Test fun aFreshSavedFixIsEnoughWithoutAnyLiveFix() {
        assertEquals(fresh2, runBlocking { resolver(null, fresh2, old1, gps).resolve() })
    }

    @Test fun aFreshOsCachedFixIsUsedBeforeAskingForANewOne() {
        val log = mutableListOf<String>()
        assertEquals(fresh1, runBlocking { resolver(null, old1, fresh1, gps, log).resolve() })
        assertEquals(listOf("mem", "saved", "os"), log)
    }

    @Test fun anOldSavedFixDoesNotBeatAFreshGpsReading() {
        // The bug being fixed: a position from minutes ago was sent even though GPS could give a current one
        assertEquals(gps, runBlocking { resolver(null, old1, null, gps).resolve() })
    }

    @Test fun withOnlyOldFixesTheWaitForANewOneIsShort() {
        val waits = mutableListOf<Long>()
        runBlocking { resolver(old1, old2, null, null, waits = waits).resolve() }
        assertEquals(listOf(BestLocationResolver.QUICK_WAIT_MS), waits)
    }

    @Test fun withNothingAtAllTheWaitIsLonger() {
        val waits = mutableListOf<Long>()
        runBlocking { resolver(waits = waits).resolve() }
        assertEquals(listOf(BestLocationResolver.COLD_WAIT_MS), waits)
    }

    @Test fun ifNoNewFixArrivesTheFreshestOldOneIsSent() {
        assertEquals(old2, runBlocking { resolver(old1, old2, null, null).resolve() })
        assertEquals(old1, runBlocking { resolver(null, null, old1, null).resolve() })
    }

    @Test fun aSourceThatThrowsIsSkipped() {
        assertEquals(gps, runBlocking { resolver(active = gps, osThrows = true).resolve() })
    }

    @Test fun aRecentButCoarseFixIsNotTrustedSoANewOneIsAskedFor() {
        val coarse = LocationModel(14.1, 121.0, 800f, now - 5_000)   // a network guess, ±800 m
        assertEquals(gps, runBlocking { resolver(coarse, null, null, gps).resolve() })
        assertEquals(coarse, runBlocking { resolver(coarse, null, null, null).resolve() })   // still better than nothing
    }

    @Test fun noLocationAnywhereGivesNull() {
        assertNull(runBlocking { resolver().resolve() })
    }

    // ═══ GpsWatchdog ═════════════════════════════════════════════════════════

    @Test fun directGpsStartsOnlyWhenFusedHasBeenSilentWithGpsOn() {
        val t = 1_000_000L
        fun need(lastFused: Long, gpsOn: Boolean = true, started: Long = t - 600_000) =
            GpsWatchdog.needsDirectGps(t, started, lastFused, gpsOn)
        assertFalse(need(lastFused = t - 5_000))                        // fused is delivering
        assertTrue(need(lastFused = t - 31_000))                        // silent for 31 s
        assertFalse(need(lastFused = t - 31_000, gpsOn = false))        // GPS is off: nothing to listen to
        assertTrue(need(lastFused = 0L))                                // never delivered since start
        assertFalse(need(lastFused = 0L, started = t - 10_000))         // just started: give fused a chance
    }
}
