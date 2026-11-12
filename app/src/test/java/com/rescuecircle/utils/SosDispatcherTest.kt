package com.rescuecircle.utils

import com.rescuecircle.model.LocationModel
import com.rescuecircle.utils.OfflineQueueManager.OfflineSos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SosDispatcherTest {

    private val now = 1_700_000_000_000L
    private val fix = LocationModel(14.5995, 120.9842, 8f, now - 5_000)       // 5 s old
    private val place = "Rizal Ave, Santa Cruz, Manila (14.59950, 120.98420)"

    /** Fakes that record what happened, in order. */
    private class Harness(
        var online: Boolean = true,
        var submitFails: Boolean = false,
        var smsFailsFor: Set<String> = emptySet()
    ) {
        val events = mutableListOf<String>()
        val texts = mutableListOf<Pair<String, String>>()
        val submitted = mutableListOf<OfflineSos>()
        val queued = mutableListOf<OfflineSos>()

        val dispatcher = SosDispatcher(
            sendSms = { number, msg ->
                events += "sms:$number"
                if (number in smsFailsFor) throw RuntimeException("no signal")
                texts += number to msg
            },
            submit = { sos ->
                events += "submit"
                if (submitFails) throw RuntimeException("firestore down")
                submitted += sos
            },
            queue = { sos -> events += "queue"; queued += sos },
            isOnline = { online }
        )
    }

    private fun request(
        contacts: List<Pair<String, String>> = listOf("Maria Santos" to "+639171111111"),
        uid: String? = "uid-1",
        fix: LocationModel? = this.fix,
        place: String? = this.place,
        reason: String = "SOS",
        suffix: String = "",
        barangay: Pair<String, String>? = null,
        commandCenter: String? = null
    ) = SosDispatcher.Request(
        displayName = "Juan Dela Cruz", reason = reason, countSuffix = suffix,
        contacts = contacts, uid = uid, fix = fix, place = place, nowMs = now, barangay = barangay, commandCenter = commandCenter
    )

    private fun run(h: Harness, r: SosDispatcher.Request) = runBlocking { h.dispatcher.dispatch(r) }

    // ── Texts ───────────────────────────────────────────────────────────────

    @Test fun itCountsTheTextsThatWentOutSoTheCardCanSaySentBySms() {
        val h = Harness(smsFailsFor = setOf("+63922"))
        run(h, request(contacts = listOf("Maria Santos" to "+63911", "Pedro Reyes" to "+63922")))
        assertEquals(1, h.dispatcher.textsSent)                 // one went, one failed
        val none = Harness(smsFailsFor = setOf("+63911"))
        run(none, request(contacts = listOf("Maria Santos" to "+63911")))
        assertEquals(0, none.dispatcher.textsSent)              // nobody was told: the card must stay "Not Sent Yet"
    }

    @Test fun textsEveryContactWithTheirOwnName() {
        val h = Harness()
        run(h, request(contacts = listOf("Maria Santos" to "+63911", "Pedro Reyes" to "+63922", "Ana Cruz" to "+63933")))
        assertEquals(listOf("+63911", "+63922", "+63933"), h.texts.map { it.first })
        assertTrue(h.texts[0].second.startsWith("Maria"))
        assertTrue(h.texts[1].second.contains("Pedro"))
        assertTrue(h.texts[2].second.contains("Ana"))
    }

    @Test fun contactsGetDifferentWordingSoCarriersDoNotFlagThemAsDuplicates() {
        val h = Harness()
        run(h, request(contacts = listOf("A" to "1", "B" to "2", "C" to "3")))
        assertEquals(3, h.texts.map { it.second.replace(Regex("^\\w+"), "") }.toSet().size)
    }

    @Test fun textsCarryNameReasonPlaceAndTheCountSuffix() {
        val h = Harness()
        run(h, request(reason = "CRASH DETECTED!", suffix = " (2/5)"))
        val msg = h.texts.single().second
        assertTrue(msg, "Juan Dela Cruz" in msg)
        assertTrue(msg, "crash detected" in msg.lowercase())
        assertTrue(msg, place in msg)
        assertTrue(msg, " (2/5) Ref " in msg)
    }

    private val brgy = "San Pedro" to "+639170000001"

    @Test fun barangayIsTextedWithTheCodeWhenTheSosCannotReachTheServer() {
        val h = Harness().apply { online = false }
        run(h, request(barangay = brgy))
        val (number, msg) = h.texts.last()
        assertEquals("+639170000001", number)
        assertEquals("Juan", SosCode.decode(msg)?.name)
    }

    @Test fun barangayIsNotTextedWhenTheSosWasSubmitted() {
        val h = Harness()
        run(h, request(barangay = brgy))
        assertTrue(h.texts.none { it.first == "+639170000001" })
    }

    @Test fun barangayIsNotTextedJustBecauseNobodyIsSignedInAndNotTwiceWhenAlreadyAContact() {
        val h = Harness()
        run(h, request(uid = null, barangay = brgy))
        assertTrue(h.texts.none { it.first == "+639170000001" })
        val h2 = Harness().apply { online = false }
        run(h2, request(contacts = listOf("Official" to "+63 917 000 0001"), barangay = brgy))
        assertEquals(1, h2.texts.size)
    }

    @Test fun commandCenterIsTextedOnceWithTheBarangayWhenTheSosCannotReachTheServer() {
        val h = Harness().apply { online = false }
        run(h, request(barangay = brgy, commandCenter = "+63 917 000 0002"))
        assertEquals(listOf("+639170000001", "+63 917 000 0002"), h.texts.drop(1).map { it.first })
        val same = Harness().apply { online = false }
        run(same, request(barangay = brgy, commandCenter = "+639170000001"))   // the same number is not texted twice
        assertEquals(1, same.texts.count { it.first == "+639170000001" })
    }

    @Test fun commandCenterIsNotTextedWhenSubmittedOrWhenItsNumberIsBlankOrInvalid() {
        val ok = Harness()
        run(ok, request(commandCenter = "+639170000002"))
        assertTrue(ok.texts.none { it.first == "+639170000002" })
        listOf("", "  ", "12345", "call me", "+63 917 abc 0002").forEach { bad ->
            val h = Harness().apply { online = false }
            run(h, request(commandCenter = bad))
            assertEquals("$bad must not be texted", 1, h.texts.size)   // only the emergency contact
        }
    }

    @Test fun aFailedBarangayTextDoesNotChangeTheOutcome() {
        val h = Harness().apply { online = false; smsFailsFor = setOf("+639170000001") }
        assertEquals(SosDispatcher.Outcome.QUEUED, run(h, request(barangay = brgy)))
    }

    @Test fun everyTextEndsWithTheCodeAnAdminCanPaste() {
        val h = Harness()
        run(h, request())
        val decoded = SosCode.decode(h.texts.single().second)
        assertEquals("Juan", decoded?.name)
        assertEquals(14.5995, decoded!!.latitude, 0.00001)
    }

    @Test fun aManualSosHasNoCountSuffix() {
        val h = Harness()
        run(h, request(suffix = ""))
        assertFalse(h.texts.single().second.contains("/5)"))
    }

    @Test fun anOldFixIsFlaggedAsLastKnown() {
        val h = Harness()
        run(h, request(fix = fix.copy(timestamp = now - 12 * 60_000L)))
        assertTrue(h.texts.single().second, "last known, 12 min ago" in h.texts.single().second)
    }

    @Test fun noFixSaysSoInsteadOfSendingZeroZero() {
        val h = Harness()
        run(h, request(fix = null, place = null))
        val msg = h.texts.single().second
        assertTrue(msg, "Location unavailable (no GPS fix)" in msg)
        assertFalse(msg, "0.00000" in msg)
    }

    @Test fun noContactsMeansNoTextsButTheRecordIsStillWritten() {
        val h = Harness()
        val outcome = run(h, request(contacts = emptyList()))
        assertTrue(h.texts.isEmpty())
        assertEquals(SosDispatcher.Outcome.SUBMITTED, outcome)
    }

    @Test fun oneFailingTextDoesNotStopTheOthersOrTheRecord() {
        val h = Harness(smsFailsFor = setOf("+63911"))
        val outcome = run(h, request(contacts = listOf("A" to "+63911", "B" to "+63922")))
        assertEquals(listOf("+63922"), h.texts.map { it.first })
        assertEquals(SosDispatcher.Outcome.SUBMITTED, outcome)
    }

    // ── The record: Firestore, or the offline queue ─────────────────────────

    @Test fun onlineWritesToFirestoreAndDoesNotQueue() {
        val h = Harness()
        assertEquals(SosDispatcher.Outcome.SUBMITTED, run(h, request()))
        assertEquals(1, h.submitted.size)
        assertTrue(h.queued.isEmpty())
    }

    @Test fun offlineQueuesAndDoesNotTryFirestore() {
        val h = Harness(online = false)
        assertEquals(SosDispatcher.Outcome.QUEUED, run(h, request()))
        assertEquals(1, h.queued.size)
        assertFalse("submit" in h.events)
    }

    @Test fun aFailedFirestoreWriteFallsBackToTheQueue() {
        val h = Harness(submitFails = true)
        assertEquals(SosDispatcher.Outcome.QUEUED, run(h, request()))
        assertEquals(listOf("sms:+639171111111", "submit", "queue"), h.events)
    }

    @Test fun signedOutSendsTextsOnlyAndQueuesNothing() {
        val h = Harness()
        assertEquals(SosDispatcher.Outcome.SMS_ONLY, run(h, request(uid = null)))
        assertEquals(1, h.texts.size)
        assertTrue(h.submitted.isEmpty() && h.queued.isEmpty())
    }

    @Test fun textsGoOutBeforeAnythingTouchesTheNetwork() {
        val h = Harness()
        run(h, request(contacts = listOf("A" to "1", "B" to "2")))
        assertEquals(listOf("sms:1", "sms:2", "submit"), h.events)
    }

    @Test fun textsAreSentEvenWhenOfflineBecauseThatIsTheirPurpose() {
        val h = Harness(online = false)
        run(h, request())
        assertEquals(1, h.texts.size)
    }

    // ── What is written ─────────────────────────────────────────────────────

    @Test fun theRecordHasTheUserPositionReasonAndTime() {
        val h = Harness()
        run(h, request(reason = "SHAKE SOS!"))
        val sos = h.submitted.single()
        assertEquals("uid-1", sos.userId)
        assertEquals("Juan Dela Cruz", sos.userName)
        assertEquals(14.5995, sos.latitude, 1e-9)
        assertEquals(120.9842, sos.longitude, 1e-9)
        assertEquals("SHAKE SOS!", sos.reason)
        assertEquals(now, sos.timestamp)
        assertEquals("pending", sos.status)
        assertTrue(sos.locationKnown)
    }

    @Test fun withNoFixTheRecordSaysTheLocationIsUnknown() {
        val h = Harness()
        run(h, request(fix = null, place = null))
        val sos = h.submitted.single()
        assertFalse(sos.locationKnown)
        assertEquals(0.0, sos.latitude, 0.0)
        assertEquals(0.0, sos.longitude, 0.0)
    }

    @Test fun theQueuedRecordIsTheSameAsWhatWouldHaveBeenWritten() {
        val online = Harness(); run(online, request())
        val offline = Harness(online = false); run(offline, request())
        assertEquals(online.submitted.single(), offline.queued.single())
    }
}
