package com.rescuecircle.ui.admin

import com.rescuecircle.model.Agency
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Report
import org.junit.Assert.assertEquals
import org.junit.Test

class AdminScopeTest {
    private val west = AreaBorder("West", listOf(listOf(14.50 to 121.00, 14.50 to 121.10, 14.60 to 121.10, 14.60 to 121.00)))
    private val east = AreaBorder("East", listOf(listOf(14.50 to 121.10, 14.50 to 121.20, 14.60 to 121.20, 14.60 to 121.10)))
    private val areas = listOf(west, east)

    private fun report(lon: Double, type: String?, sos: Boolean = false, department: String? = null) =
        Report.fromMap("r", sos, buildMap {
            put("latitude", 14.55); put("longitude", lon); put("timestamp", 1L); put("status", "pending")
            type?.let { put("type", it) }; department?.let { put("department", it) }
        })

    @Test fun anAdminSeesTheirBarangayAndTheirAgencyOnly() {
        val fireInWest = report(121.05, "fire"); val crimeInWest = report(121.05, "crime"); val fireInEast = report(121.15, "fire")
        assertEquals(true, AdminScope.sees("West", areas, Agency.FIRE, fireInWest))
        assertEquals(false, AdminScope.sees("West", areas, Agency.FIRE, crimeInWest))    // the police's, not the fire station's
        assertEquals(false, AdminScope.sees("West", areas, Agency.FIRE, fireInEast))     // another barangay's
    }

    @Test fun anSosReachesEveryAdminOfTheBarangay() {
        val sosInWest = report(121.05, null, sos = true)
        assertEquals(true, AdminScope.sees("West", areas, Agency.CRIME, sosInWest))
        assertEquals(false, AdminScope.sees("West", areas, Agency.CRIME, report(121.15, null, sos = true)))
    }

    @Test fun noBarangayOrNoAgencyDoesNotNarrow() {
        val crimeInEast = report(121.15, "crime")
        assertEquals(true, AdminScope.sees(null, areas, null, crimeInEast))               // the Command Center
        assertEquals(true, AdminScope.sees(null, areas, Agency.CRIME, crimeInEast))       // agency only
        assertEquals(false, AdminScope.sees(null, areas, Agency.FIRE, crimeInEast))
        assertEquals(true, AdminScope.sees("West", areas, null, report(121.05, "crime"))) // barangay only
    }

    @Test fun whatTheCommandCenterRoutesIsVisibleWhereverItHappened() {
        val fireInEast = Report.fromMap("r", false, mapOf("latitude" to 14.55, "longitude" to 121.15, "timestamp" to 1L, "type" to "fire", "sentTo" to listOf("West")))
        assertEquals(true, AdminScope.sees("West", areas, Agency.CRIME, fireInEast))                  // sent to my barangay
        assertEquals(false, AdminScope.sees("East", areas, Agency.CRIME, fireInEast.copy(sentTo = emptyList())))   // not mine, not my agency
        val assigned = fireInEast.copy(sentTo = emptyList(), assignedTo = "me")
        assertEquals(true, AdminScope.sees("West", areas, Agency.CRIME, assigned, myUid = "me"))
        assertEquals(false, AdminScope.sees("West", areas, Agency.CRIME, assigned, myUid = "someone-else"))
    }

    @Test fun aLabelDecidesWhichAgencySeesAnSos() {
        val sos = report(121.05, null, sos = true)
        assertEquals(true, AdminScope.sees("West", areas, Agency.CRIME, sos))
        val labelled = sos.copy(label = "Medical")
        assertEquals(true, AdminScope.sees("West", areas, Agency.MEDICAL, labelled))
        assertEquals(false, AdminScope.sees("West", areas, Agency.CRIME, labelled))
    }
}
