package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SosCodeTest {
    private val at = 1_793_000_000_000L   // Oct 2026, a whole minute

    @Test fun roundTripsNamePositionAndMinute() {
        val d = SosCode.decode(SosCode.encode("Juan dela Cruz", 14.5995, 120.9842, at))!!
        assertEquals("Juan", d.name)
        assertEquals(14.5995, d.latitude, 0.00001); assertEquals(120.9842, d.longitude, 0.00001)
        assertEquals(at / 60_000L, d.atMs / 60_000L)
    }

    @Test fun worksWestAndSouthOfZeroAndWithNoName() {
        val d = SosCode.decode(SosCode.encode("", -33.8688, -70.6483, at))!!
        assertEquals("", d.name)
        assertEquals(-33.8688, d.latitude, 0.00001); assertEquals(-70.6483, d.longitude, 0.00001)
    }

    @Test fun accentsAreDroppedAndLongNamesCut() {
        assertEquals("Nino", SosCode.decode(SosCode.encode("Niño", 14.5, 121.0, at))!!.name)
        assertEquals(SosCode.MAX_NAME, SosCode.decode(SosCode.encode("Bartholomew-Maximilian", 14.5, 121.0, at))!!.name.length)
    }

    @Test fun fillerMakesEveryCodeDifferentYetDecodable() {
        val a = SosCode.encode("Ana", 14.5, 121.0, at, Random(1))
        val b = SosCode.encode("Ana", 14.5, 121.0, at, Random(2))
        assertNotEquals(a, b)
        assertEquals(SosCode.decode(a), SosCode.decode(b))
    }

    @Test fun codeStaysShortEnoughForAnSms() {
        assertTrue(SosCode.encode("Bartholomew", 14.5995, 120.9842, at).length <= 50)
    }

    @Test fun isFoundInsideAnOrdinaryTextAndInLowerCase() {
        val code = SosCode.encode("Ana", 14.5995, 120.9842, at)
        val sms = "Hi Ben please respond. Ana triggered sos. Rizal St, Pateros $code"
        assertEquals("Ana", SosCode.decode(sms)!!.name)
        assertEquals("Ana", SosCode.decode(sms.lowercase())!!.name)
        assertEquals("Ana", SosCode.decode(code.removePrefix("Ref "))!!.name)            // typed without "Ref"
        assertEquals("Ana", SosCode.decode(code.removePrefix("Ref ").lowercase())!!.name)
        assertNull(SosCode.decode("Call 0917-123-4567 or 2026-10-28 now"))               // a number is not a code
    }

    @Test fun aChangedCharacterIsRejected() {
        val code = SosCode.encode("Ana", 14.5995, 120.9842, at)
        val i = code.indexOf('-') - 1                      // last character of the first group (a filler or data char)
        val firstData = code.indexOf(' ') + 1              // first character of the first group is data
        val bad = code.replaceRange(firstData, firstData + 1, if (code[firstData] == 'A') "B" else "A")
        assertNull(SosCode.decode(bad))
        assertNotNull(i)
    }

    @Test fun textWithoutACodeOrWithOutOfRangeOnesGivesNothing() {
        assertNull(SosCode.decode("Ana needs help at 14.59950, 120.98420"))
        assertNull(SosCode.decode("Ref ABCD-EFGH"))
        assertNull(SosCode.decode(""))
    }

    @Test fun aTextCarryingTheFirstNameMatchesTheFullName() {
        assertTrue(SosCode.sameFirstName("Irene", "Irene Macaburas"))
        assertFalse(SosCode.sameFirstName("Irene", "Ian Macaburas"))
        assertFalse(SosCode.sameFirstName("", "  "))   // no name on either side is not a match
        assertFalse(SosCode.sameFirstName(null, "Irene"))
    }
}
