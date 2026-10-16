package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpIdentityTest {
    @Test fun withoutAContactItNamesOnlyTheApp() =
        assertEquals("RescueCircle/1.0 (Android emergency app)", HttpIdentity.userAgent(contact = ""))

    @Test fun aContactIsAppended() =
        assertEquals("RescueCircle/1.0 (Android emergency app; contact: ops@example.com)",
            HttpIdentity.userAgent(contact = "ops@example.com"))

    @Test fun detailComesBeforeTheContact() =
        assertEquals("RescueCircle/1.0 (Android emergency app; offline map download; contact: a@b.c)",
            HttpIdentity.userAgent("offline map download", "a@b.c"))

    @Test fun aBlankContactIsLeftOut() =
        assertEquals("RescueCircle/1.0 (Android emergency app)", HttpIdentity.userAgent(contact = "   "))

    @Test fun lineBreaksAndParenthesesCannotEscapeTheHeader() {
        val ua = HttpIdentity.userAgent(contact = "a@b.c\r\nX-Evil: 1)(")
        assertEquals("RescueCircle/1.0 (Android emergency app; contact: a@b.cX-Evil: 1)", ua)
        assertEquals(false, ua.contains('\n') || ua.contains('\r'))
    }
}
