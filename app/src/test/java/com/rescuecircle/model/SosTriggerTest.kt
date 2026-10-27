package com.rescuecircle.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SosTriggerTest {
    private fun sos(reason: String?, source: String? = null) =
        Report.fromMap("s1", true, mapOf("reason" to reason, "source" to source))

    @Test fun `the SOS button and shake are told apart by the reason the app stored`() {
        assertTrue(SosTrigger.PRESSED.matches(sos("SOS has been pressed")))
        assertFalse(SosTrigger.SHAKE.matches(sos("SOS has been pressed")))
        assertTrue(SosTrigger.SHAKE.matches(sos("SHAKE SOS!")))
        assertFalse(SosTrigger.PRESSED.matches(sos("SHAKE SOS!")))
    }

    @Test fun `an SOS saved from a text or link is the SMS fallback whatever it says`() {
        assertTrue(SosTrigger.SMS_FALLBACK.matches(sos("SHAKE SOS!", "sms_received")))
        assertTrue(SosTrigger.SMS_FALLBACK.matches(sos("SOS has been pressed", "sms_deeplink")))
        assertFalse(SosTrigger.SHAKE.matches(sos("SHAKE SOS!", "sms_received")))
        assertFalse(SosTrigger.SMS_FALLBACK.matches(sos("SHAKE SOS!")))
    }

    @Test fun `other triggers and incident reports match none`() {
        assertFalse(SosTrigger.entries.any { it.matches(sos("CRASH DETECTED!")) })
        assertFalse(SosTrigger.entries.any { it.matches(sos(null)) })
        assertFalse(SosTrigger.entries.any { it.matches(Report.fromMap("r1", false, mapOf("description" to "SOS has been pressed"))) })
    }
}
