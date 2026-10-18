package com.rescuecircle.receiver

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsSentReceiverTest {
    @Test fun noSimIsNamedInsteadOfAnErrorNumber() =
        assertEquals("no SIM card in the phone", SmsSentReceiver.describe(32))

    @Test fun otherUnknownCodesKeepTheirNumber() =
        assertEquals("error 99", SmsSentReceiver.describe(99))

    @Test fun phoneNumbersAreMasked() {
        assertEquals("…5678", SmsSentReceiver.maskedPhone("09171235678"))
        assertEquals("contact", SmsSentReceiver.maskedPhone(null))
    }
}
