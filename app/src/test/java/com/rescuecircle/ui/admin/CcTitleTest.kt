package com.rescuecircle.ui.admin

import com.rescuecircle.model.Report
import org.junit.Assert.assertEquals
import org.junit.Test

class CcTitleTest {
    private fun sos(name: String?, reason: String?) = Report.fromMap("a", true, buildMap {
        name?.let { put("userName", it) }; reason?.let { put("reason", it); put("description", it) }
        put("timestamp", 1L); put("status", "pending")
    })

    @Test fun anSosRowNamesItsSenderFirst() {
        assertEquals("Byron · SMS SOS (offline sender)", sos("Byron", "SMS SOS (offline sender)").ccTitle())
    }

    @Test fun anUnknownOrMissingNameIsLeftOut() {
        assertEquals("SOS request", sos(null, null).ccTitle())
        assertEquals("SOS request", sos("Unknown", null).ccTitle())
    }
}
