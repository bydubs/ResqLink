package com.rescuecircle.utils

import com.rescuecircle.model.Report
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResponderTextTest {
    private fun sos(userId: String, source: String?) =
        Report.fromMap("x", true, buildMap { put("userId", userId); source?.let { put("source", it) } })

    @Test fun onlyATextedSosHasANumberToText() {
        assertEquals("+639498444257", ResponderText.numberFor(sos("+639498444257", "sms_received")))
        assertNull(ResponderText.numberFor(sos("uid8s7d6f5", null)))                  // an account's own SOS: it is online, the app tells it
        assertNull(ResponderText.numberFor(sos("code-BYRON-123456", "sms_received")))  // a pasted code carries no number
        assertNull(ResponderText.numberFor(sos("12345", "sms_received")))              // too short to be a phone number
    }

    @Test fun etaRoundsUpAndNeverShowsZero() {
        assertEquals("about 1 min", ResponderText.eta(5.0))
        assertEquals("about 2 min", ResponderText.eta(61.0))
        assertEquals("about 59 min", ResponderText.eta(59 * 60.0))
        assertEquals("about 1 hr", ResponderText.eta(3600.0))
        assertEquals("about 1 hr 5 min", ResponderText.eta(3900.0))
    }

    @Test fun messageNamesTheResponderWhenKnown() {
        assertEquals("Help is on the way: Byron, about 8 min away. ResQLink", ResponderText.message(null, "Byron", 470.0))
        assertEquals("Help is on the way, about 8 min away. ResQLink", ResponderText.message(null, null, 470.0))
    }

    @Test fun aNameThatIsNotKnownIsLeftOutOfTheGreeting() {
        assertEquals("Help is on the way: Byron, about 8 min away. ResQLink", ResponderText.message("Unknown", "Byron", 470.0))
        assertEquals("Help is on the way: Byron, about 8 min away. ResQLink", ResponderText.message("  ", "Byron", 470.0))
    }

    @Test fun messageNamesTheSenderWhenKnown() {
        assertEquals("Irene, help is on the way: Byron, about 8 min away. ResQLink", ResponderText.message("Irene Macaburas", "Byron", 470.0))
    }

    @Test fun theReplyTextIsReadBackWithResponderAndEta() {
        val full = ResponderText.parse(ResponderText.message("Irene Macaburas", "Byron", 470.0))!!
        assertEquals(ResponderText.Stage.ON_THE_WAY, full.stage); assertEquals("Byron", full.responder); assertEquals("about 8 min", full.eta)
        val noName = ResponderText.parse(ResponderText.message(null, null, 3900.0))!!
        assertNull(noName.responder); assertEquals("about 1 hr 5 min", noName.eta)
        assertNull(ResponderText.parse("Help is coming soon"))                                   // not our reply
        assertNull(ResponderText.parse("Ref ABCD-EFGH  needs help"))
    }

    @Test fun arrivalAndDoneTextsAreReadBackAsTheirOwnStep() {
        val here = ResponderText.parse(ResponderText.arrived("Louise mac", "Byron"))!!
        assertEquals(ResponderText.Stage.ARRIVED, here.stage); assertEquals("Byron", here.responder)
        assertEquals("Louise, help has arrived: Byron is on scene. ResQLink", ResponderText.arrived("Louise mac", "Byron"))
        val done = ResponderText.parse(ResponderText.done("Louise mac", "Byron"))!!
        assertEquals(ResponderText.Stage.DONE, done.stage); assertEquals("Byron", done.responder)
        assertEquals(ResponderText.Stage.DONE, ResponderText.parse(ResponderText.done(null, null))!!.stage)
        assertNull(ResponderText.parse(ResponderText.done(null, null))!!.responder)
    }
}
