package com.rescuecircle.model

import com.rescuecircle.model.SyncStatus.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncStatusTest {

    private fun status(sos: Int = 0, reports: Int = 0, online: Boolean = true,
                       failed: Boolean = false, retry: Long? = null) =
        SyncStatus(sos, reports, online, failed, retry)

    // ── State ───────────────────────────────────────────────────────────────

    @Test fun nothingWaitingIsSynced() {
        assertEquals(State.SYNCED, status().state)
        assertFalse(status().hasPending)
        assertEquals(State.SYNCED, status(online = false).state)   // offline with nothing to send is fine
    }

    @Test fun waitingWithoutAConnectionWaitsForTheNetwork() {
        assertEquals(State.WAITING_FOR_NETWORK, status(sos = 1, online = false).state)
        assertEquals(State.WAITING_FOR_NETWORK, status(reports = 2, online = false).state)
    }

    @Test fun waitingWithAConnectionIsSending() {
        assertEquals(State.SENDING, status(sos = 1).state)
    }

    @Test fun waitingAfterAFailedAttemptWhileOnlineIsRetrying() {
        assertEquals(State.RETRYING, status(sos = 1, failed = true, retry = 30).state)
    }

    @Test fun lostConnectionBeatsAStaleFailure() {
        // The failure was while online; now there's no network at all, so "waiting for network"
        assertEquals(State.WAITING_FOR_NETWORK, status(sos = 1, online = false, failed = true).state)
    }

    @Test fun pendingSosIsSeparateFromPendingReports() {
        assertTrue(status(sos = 1).hasPendingSos)
        assertFalse(status(reports = 3).hasPendingSos)
        assertTrue(status(reports = 3).hasPending)
    }

    // ── Wording ─────────────────────────────────────────────────────────────

    @Test fun anUnsentSosNeverLooksDelivered() {
        assertEquals("SOS Not Sent Yet", status(sos = 1, online = false).sosHeadline())
        assertEquals("SOS Not Sent Yet", status(sos = 1, failed = true, retry = 5).sosHeadline())
        assertEquals("Sending SOS…", status(sos = 1).sosHeadline())
    }

    @Test fun anSosThatWentOutByTextSaysSoWhileItWaitsToUpload() {
        val texted = SyncStatus(1, 0, online = false, sosTexted = true)
        assertEquals("SOS Sent by SMS", texted.sosHeadline())
        assertEquals("1 SOS waiting · texted, will upload when you're online", texted.detail())
        assertEquals("SOS Not Sent Yet", SyncStatus(1, 0, online = false, sosTexted = false).sosHeadline())
    }

    @Test fun detailExplainsWhatHappensNext() {
        assertEquals("1 SOS waiting · saved on this phone, will send when you're online",
            status(sos = 1, online = false).detail())
        assertEquals("1 SOS waiting · uploading now", status(sos = 1).detail())
        assertEquals("1 SOS waiting · couldn't reach the server, retrying in 30 s",
            status(sos = 1, failed = true, retry = 30).detail())
    }

    @Test fun retryWithNoTimerYetStillReadsSensibly() {
        assertEquals("1 SOS waiting · couldn't reach the server, retrying", status(sos = 1, failed = true).detail())
    }

    @Test fun anElapsedCountdownNeverShowsNegativeSeconds() {
        assertTrue("retrying in 0 s" in status(sos = 1, failed = true, retry = -3).detail())
    }

    @Test fun waitingTextCountsAndPluralises() {
        assertEquals("1 SOS waiting", status(sos = 1).waitingText())
        assertEquals("2 SOS alerts waiting", status(sos = 2).waitingText())
        assertEquals("1 report waiting", status(reports = 1).waitingText())
        assertEquals("3 reports waiting", status(reports = 3).waitingText())
        assertEquals("1 SOS and 2 reports waiting", status(sos = 1, reports = 2).waitingText())
    }

    @Test fun nothingWaitingHasNoDetail() {
        assertEquals("", status().detail())
    }
}
