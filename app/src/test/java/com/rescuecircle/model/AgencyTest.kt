package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgencyTest {
    private fun typed(type: String?, department: String? = null, responders: List<String> = emptyList()) = Report.fromMap(
        "r1", false, mapOf("type" to type, "department" to department, "responders" to responders)
    )

    @Test fun `a report belongs to the agency for what the incident is, whoever else was sent`() {
        val fireWithPolice = typed("fire", "PNP", listOf("PNP", "BFP"))
        assertTrue(Agency.FIRE.handles(fireWithPolice))
        assertFalse(Agency.CRIME.handles(fireWithPolice))
        assertFalse(Agency.DISASTER.handles(typed("fire", "MDRRMO", listOf("MDRRMO"))))
        assertTrue(Agency.DISASTER.handles(typed("flood", "BFP")))
        assertTrue(Agency.MEDICAL.handles(typed("medical")))
        assertTrue(Agency.ACCIDENT.handles(typed("accident")))
        assertTrue(Agency.CRIME.handles(typed("crime")))
    }

    @Test fun `a report with no matching type or no type matches no typed agency`() {
        assertFalse(Agency.FIRE.handles(typed("other", "BFP")))
        assertFalse(Agency.FIRE.handles(typed(null, "BFP")))
    }

    @Test fun `LGU has no incident type so it matches reports sent to it by name`() {
        assertTrue(Agency.LGU.handles(typed("fire", "LGU")))
        assertTrue(Agency.LGU.handles(typed("fire", "BFP", listOf("BFP", "lgu"))))
        assertFalse(Agency.LGU.handles(typed("fire", "BFP")))
    }

    @Test fun `an agency covers what it handles and what was sent to it by name`() {
        val fireWithPolice = typed("fire", "BFP", listOf("BFP", "PNP"))
        assertTrue(Agency.FIRE.covers(fireWithPolice))
        assertTrue(Agency.CRIME.covers(fireWithPolice))               // the police were called to it too
        assertFalse(Agency.MEDICAL.covers(fireWithPolice))
        assertFalse(Agency.DISASTER.covers(typed("fire", "BFP", listOf("BFP"))))
        assertTrue(Agency.DISASTER.covers(typed("flood")))
    }

    @Test fun `known departments show their short tag and unknown ones show as they are`() {
        assertEquals("BFP", Agency.codeOf("Fire"))
        assertEquals("PNP", Agency.codeOf("crime"))
        assertEquals("DOH", Agency.codeOf("Medical"))
        assertEquals("LGU", Agency.codeOf("LGU"))
        assertEquals("BFP", Agency.codeOf("BFP"))
        assertEquals("MDRRMO", Agency.codeOf("Disaster"))
        assertEquals("MDRRMO", Agency.codeOf("mdrrmo"))
        assertEquals("Rescue", Agency.codeOf("Rescue"))
        assertEquals("—", Agency.codeOf(null))
        assertEquals("—", Agency.codeOf("  "))
    }
}
