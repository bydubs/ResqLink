package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Texts SmsReceiver might meet that [SmsHelperTest] doesn't cover: other places on Earth, odd
 * senders, and ordinary messages that must not be mistaken for an SOS.
 */
class SmsParsingEdgeCasesTest {

    private fun parse(body: String?) = SmsHelper.parseRescueSms(body)

    @Test fun southernAndWesternHemispheresKeepTheirSigns() {
        val p = parse("Ana, Juan needs help. SOS. Somewhere (-33.86880, -151.20930)")!!
        assertEquals("-33.86880", p[2]); assertEquals("-151.20930", p[3])
    }

    @Test fun pairOfWholeNumbersIsNotACoordinate() {
        assertNull(parse("Meet at 14, 121 near the market"))
    }

    @Test fun coordinatesWithTooFewDecimalsAreIgnored() {
        assertNull(parse("Call me at 14.5, 120.9 please"))
    }

    @Test fun aPhoneNumberOrPriceIsNotAnSos() {
        assertNull(parse("Your balance is 1,234.50 PHP. Load 0917-123-4567 now"))
    }

    @Test fun theFirstCoordinatePairWinsWhenThereAreSeveral() {
        val p = parse("Juan needs help. 14.59950, 120.98420 and also 14.00000, 121.00000")!!
        assertEquals("14.59950", p[2])
    }

    @Test fun anEmptyOrBlankBodyIsNotAnSos() {
        assertNull(parse(""))
        assertNull(parse("   "))
    }

    @Test fun aNameWithAnAccentOrApostropheIsKept() {
        val p = parse("Maria, Zoë O'Brien needs help. SOS. Place (14.59950, 120.98420)")!!
        assertEquals("Zoë O'Brien", p[1])
    }

    @Test fun aMissingNameStillParsesTheCoordinates() {
        val p = parse("SOS at (14.59950, 120.98420)")!!
        assertEquals("", p[1])
        assertEquals("14.59950", p[2])
    }

    @Test fun legacyFormatWithSpacesAroundThePipesStillGivesTrimmableFields() {
        val p = parse("RESCUE| Juan |14.5995|120.9842")!!
        assertEquals("Juan", p[1].trim())
    }

    @Test fun theCoordinatesRoundTripAsNumbersTheReceiverCanUse() {
        val p = parse("Maria, Juan needs help. SOS. Somewhere (14.59950, 120.98420)")!!
        assertNotNull(p[2].toDoubleOrNull()); assertNotNull(p[3].toDoubleOrNull())
        assertEquals(14.5995, p[2].toDouble(), 1e-9)
    }

    @Test fun outOfRangeCoordinatesParseButAreForTheReceiverToReject() {
        // The parser only extracts; SmsReceiver refuses to relay anything outside ±90 / ±180
        val p = parse("Juan needs help. SOS. Nowhere (999.00000, 999.00000)")!!
        assertEquals(999.0, p[2].toDouble(), 0.0)
    }
}
