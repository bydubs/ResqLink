package com.rescuecircle.utils

import com.rescuecircle.receiver.SmsSentReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAlertPolicyTest {

    private val grace = 60_000L

    @Test fun neverAlertsWhileOnline() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(true, 0)
        assertFalse(p.shouldAlert(10 * grace))
    }

    @Test fun doesNotAlertBeforeTheGracePeriodEnds() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 1_000)
        assertFalse(p.shouldAlert(1_000 + grace - 1))
    }

    @Test fun alertsOnceTheGracePeriodHasPassed() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 1_000)
        assertTrue(p.shouldAlert(1_000 + grace))
    }

    @Test fun alertsOnlyOncePerOfflineEpisode() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 0)
        assertTrue(p.shouldAlert(grace))
        assertFalse(p.shouldAlert(2 * grace))
        p.onConnectivity(false, 3 * grace)          // still offline: same episode
        assertFalse(p.shouldAlert(4 * grace))
    }

    @Test fun aShortOutageNeverAlerts() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 0)
        p.onConnectivity(true, 20_000)              // back before the grace period ended
        assertFalse(p.shouldAlert(grace + 1))
    }

    @Test fun reArmsAfterTheConnectionReturns() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 0)
        assertTrue(p.shouldAlert(grace))
        p.onConnectivity(true, 2 * grace)
        p.onConnectivity(false, 3 * grace)
        assertFalse(p.shouldAlert(3 * grace + 1))
        assertTrue(p.shouldAlert(4 * grace))
    }

    @Test fun repeatedOfflineReportsDoNotRestartTheClock() {
        val p = OfflineAlertPolicy(grace)
        p.onConnectivity(false, 0)
        p.onConnectivity(false, 50_000)             // second "lost" event during the same outage
        assertTrue(p.shouldAlert(grace))
    }

    @Test fun phoneNumbersAreMaskedInSmsFailureMessages() {
        assertEquals("…4567", SmsSentReceiver.maskedPhone("+639171234567"))
        assertEquals("contact", SmsSentReceiver.maskedPhone(null))
        assertEquals("contact", SmsSentReceiver.maskedPhone("123"))
    }
}
