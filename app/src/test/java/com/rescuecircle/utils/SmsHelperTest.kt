package com.rescuecircle.utils

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class SmsHelperTest {

    private lateinit var savedLocale: Locale

    @Before fun saveLocale()    { savedLocale = Locale.getDefault() }
    @After  fun restoreLocale() { Locale.setDefault(savedLocale) }

    private val place = "Rizal Ave, Santa Cruz, Manila (14.59950, 120.98420)"

    // ── Round trip: every outgoing template must parse back to name + coords ──

    @Test fun parsesEveryOutgoingTemplate() {
        for (idx in 0..2) {
            val sms = SmsHelper.buildSosMessage(
                name = "Juan Dela Cruz", lat = 14.5995, lon = 120.9842,
                reason = "CRASH DETECTED!", recipientName = "Maria Santos",
                locationLink = place, templateIndex = idx
            ) + " (1/5)"
            val parts = SmsHelper.parseRescueSms(sms)
            assertArrayEquals("template $idx: $sms",
                arrayOf("RC", "Juan Dela Cruz", "14.59950", "120.98420"), parts)
        }
    }

    @Test fun parsesTemplateWithoutRecipient() {
        val sms = SmsHelper.buildSosMessage("Juan", 14.5995, 120.9842, locationLink = place)
        assertEquals("Juan", SmsHelper.parseRescueSms(sms)!![1])
    }

    @Test fun parsesOsmUrl() {
        val parts = SmsHelper.parseRescueSms("Help https://www.openstreetmap.org/?mlat=14.5995&mlon=120.9842&zoom=16")
        assertArrayEquals(arrayOf("RC", "", "14.5995", "120.9842"), parts)
    }

    @Test fun parsesLegacyRescueFormat() {
        val parts = SmsHelper.parseRescueSms("RESCUE|Juan|14.5995|120.9842")
        assertArrayEquals(arrayOf("RESCUE", "Juan", "14.5995", "120.9842"), parts)
    }

    @Test fun ignoresOrdinarySms() {
        assertNull(SmsHelper.parseRescueSms("See you at 5pm, bring 2 chairs"))
        assertNull(SmsHelper.parseRescueSms(null))
    }

    // ── Locale safety ─────────────────────────────────────────────────────────

    @Test fun coordinatesUseDotDecimalInAnyLocale() {
        Locale.setDefault(Locale.GERMANY)          // uses ',' as decimal separator
        assertEquals("14.59950, 120.98420", SmsHelper.formatCoords(14.5995, 120.9842))
        assertEquals(
            "https://www.openstreetmap.org/?mlat=14.599500&mlon=120.984200&zoom=16",
            SmsHelper.buildOsmUrl(14.5995, 120.9842)
        )
    }

    // ── Location line ─────────────────────────────────────────────────────────

    @Test fun noFixSaysLocationUnavailable() {
        assertEquals("Location unavailable (no GPS fix)", SmsHelper.formatSosLocation(null, 0))
    }

    @Test fun freshFixIsUnchanged() {
        assertEquals(place, SmsHelper.formatSosLocation(place, 60_000))
    }

    @Test fun staleFixIsLabelledWithAge() {
        assertEquals("$place (last known, 12 min ago)", SmsHelper.formatSosLocation(place, 12 * 60_000L))
        assertTrue(SmsHelper.formatSosLocation(place, 3 * 3_600_000L).endsWith("(last known, 3 h ago)"))
        assertTrue(SmsHelper.formatSosLocation(place, 3 * 86_400_000L).endsWith("(last known, 3 days ago)"))
    }

    @Test fun noInternetAlertNamesTheProblemAndLastTrackedLocation() {
        val msg = SmsHelper.buildDeviceAlertMessage(
            SmsHelper.DeviceAlert.NO_INTERNET, "Ana Cruz", "Rizal Ave (14.59950, 120.98420)", "Ben Reyes")
        assertEquals(
            "Ben, Ana Cruz has no internet (mobile data and Wi-Fi are off). " +
                "Last tracked location: Rizal Ave (14.59950, 120.98420)", msg)
    }

    @Test fun gpsAndInternetOffAlertIsADifferentMessage() {
        val location = "Rizal Ave (14.59950, 120.98420)"
        val noInternet = SmsHelper.buildDeviceAlertMessage(SmsHelper.DeviceAlert.NO_INTERNET, "Ana", location)
        val both = SmsHelper.buildDeviceAlertMessage(SmsHelper.DeviceAlert.NO_GPS_NO_INTERNET, "Ana", location)
        assertTrue(both != noInternet)
        assertTrue(both.contains("GPS and internet are both off"))
        assertTrue(both.endsWith("Last tracked location: $location"))
    }

    @Test fun deviceAlertOmitsTheGreetingWhenThereIsNoRecipientName() {
        val msg = SmsHelper.buildDeviceAlertMessage(SmsHelper.DeviceAlert.NO_INTERNET, "Ana", "somewhere")
        assertTrue(msg.startsWith("Ana has no internet"))
    }

    @Test fun deviceAlertShowsWhenTheLocationIsStale() {
        val location = SmsHelper.formatSosLocation("Rizal Ave", 20 * 60_000L)
        val msg = SmsHelper.buildDeviceAlertMessage(SmsHelper.DeviceAlert.NO_INTERNET, "Ana", location)
        assertTrue(msg.endsWith("Rizal Ave (last known, 20 min ago)"))
    }

    @Test fun deviceAlertWithNoLocationSaysSo() {
        val msg = SmsHelper.buildDeviceAlertMessage(
            SmsHelper.DeviceAlert.NO_INTERNET, "Ana", SmsHelper.formatSosLocation(null, 0L))
        assertTrue(msg.endsWith("Location unavailable (no GPS fix)"))
    }
}
