package com.rescuecircle.model

import com.rescuecircle.ui.admin.reports.StatisticsFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class StatisticsTest {
    private val zone = Statistics.MANILA
    private val now = Calendar.getInstance(zone).apply { set(2026, Calendar.OCTOBER, 26, 15, 0, 0) }.timeInMillis
    private fun at(day: Int, hour: Int) =
        Calendar.getInstance(zone).apply { set(2026, Calendar.OCTOBER, day, hour, 0, 0) }.timeInMillis

    private fun r(id: String, sos: Boolean, t: Long, v: Verification, user: String = "u$id", type: String? = null) =
        Report.fromMap(id, sos, buildMap {
            put("timestamp", t); put("verification", v.raw); put("userId", user); put("userName", "Name $user")
            type?.let { put("type", it) }
        })

    @Test fun todayCountsOnlyThisManilaDay() {
        val s = Statistics.from(
            listOf(r("1", true, at(26, 1), Verification.CONFIRMED)),
            listOf(r("2", false, at(25, 23), Verification.CONFIRMED), r("3", false, at(26, 9), Verification.FALSE_ALARM)),
            StatsPeriod.TODAY, now, zone)
        assertEquals(2, s.total); assertEquals(1, s.sosCount); assertEquals(1, s.reportCount)
        assertEquals(1, s.confirmed); assertEquals(1, s.falseAlarms)
    }

    @Test fun weekReachesBackSixDaysAndAllHasNoLimit() {
        val old = r("1", false, at(1, 9), Verification.UNVERIFIED)
        val week = r("2", false, at(20, 9), Verification.UNVERIFIED)
        assertEquals(1, Statistics.from(emptyList(), listOf(old, week), StatsPeriod.WEEK, now, zone).total)
        assertEquals(2, Statistics.from(emptyList(), listOf(old, week), StatsPeriod.ALL, now, zone).total)
    }

    @Test fun falseAlarmRateIsAmongReachedReportersOnly() {
        val list = listOf(
            r("1", false, at(26, 1), Verification.CONFIRMED), r("2", false, at(26, 2), Verification.CONFIRMED),
            r("3", false, at(26, 3), Verification.CONFIRMED), r("4", false, at(26, 4), Verification.FALSE_ALARM),
            r("5", false, at(26, 5), Verification.UNREACHABLE), r("6", false, at(26, 6), Verification.UNVERIFIED))
        val s = Statistics.from(emptyList(), list, StatsPeriod.TODAY, now, zone)
        assertEquals(0.25, s.falseAlarmRate!!, 0.0001)
        assertEquals(5.0 / 6, s.verifiedShare!!, 0.0001)
        assertNull(Statistics.from(emptyList(), emptyList(), StatsPeriod.TODAY, now, zone).falseAlarmRate)
    }

    @Test fun repeatFalseAlarmsAreFlaggedAndTypesRanked() {
        val list = listOf(
            r("1", false, at(26, 1), Verification.FALSE_ALARM, "x", "fire"),
            r("2", false, at(26, 1), Verification.FALSE_ALARM, "x", "fire"),
            r("3", false, at(26, 1), Verification.FALSE_ALARM, "y", "flood"))
        val s = Statistics.from(emptyList(), list, StatsPeriod.TODAY, now, zone)
        assertEquals(listOf(FlaggedUser("x", "Name x", 2)), s.flaggedUsers)
        assertEquals(IncidentType.FIRE to 2, s.byType.first())
        assertEquals(1, s.busiestHour)
    }

    @Test fun byAreaSplitsByBarangayAndLeavesOutReportsWithoutLocation() {
        val a = AreaBorder("A", listOf(listOf(0.0 to 0.0, 0.0 to 2.0, 2.0 to 2.0, 2.0 to 0.0)))
        val b = AreaBorder("B", listOf(listOf(0.0 to 3.0, 0.0 to 5.0, 2.0 to 5.0, 2.0 to 3.0)))
        fun at(id: String, lat: Double?, lon: Double?, v: Verification) =
            Report.fromMap(id, false, buildMap {
                put("timestamp", at(26, 9)); put("verification", v.raw)
                lat?.let { put("latitude", it) }; lon?.let { put("longitude", it) }
            })
        val list = listOf(
            at("1", 1.0, 1.0, Verification.CONFIRMED), at("2", 1.0, 1.5, Verification.FALSE_ALARM),
            at("3", 1.0, 4.0, Verification.CONFIRMED), at("4", 9.0, 9.0, Verification.UNVERIFIED),
            at("5", null, null, Verification.CONFIRMED))
        val rows = Statistics.byArea(listOf(a, b), emptyList(), list, StatsPeriod.TODAY, now, zone)
        assertEquals(listOf("A", "B", Areas.OUTSIDE), rows.map { it.first })
        assertEquals(listOf(2, 1, 1), rows.map { it.second.total })
        assertEquals(0.5, rows.first().second.falseAlarmRate!!, 0.0001)
    }

    private val west = AreaBorder("West", listOf(listOf(14.50 to 121.00, 14.50 to 121.10, 14.60 to 121.10, 14.60 to 121.00)))
    private val east = AreaBorder("East", listOf(listOf(14.50 to 121.10, 14.50 to 121.20, 14.60 to 121.20, 14.60 to 121.10)))

    private fun at(lat: Double, lon: Double, barangay: String? = null) =
        Report.fromMap("x", false, buildMap {
            put("latitude", lat); put("longitude", lon); put("timestamp", at(26, 9))
            barangay?.let { put("barangay", it) }
        })

    @Test fun adminSetBarangayBeatsGpsInFilterAndStatistics() {
        val drifted = at(14.55, 121.0997, barangay = "East")   // GPS says West, the reporter is in East
        val areas = listOf(west, east)
        assertEquals("East", Areas.barangayOf(areas, drifted))
        assertEquals("West", Areas.barangayOf(areas, drifted.copy(barangay = null)))
        assertEquals(true, Areas.matches(areas, "East", drifted))
        assertEquals(false, Areas.matches(areas, "West", drifted))
        val rows = Statistics.byArea(areas, emptyList(), listOf(drifted), StatsPeriod.TODAY, now, zone)
        assertEquals(listOf("East"), rows.map { it.first })
    }

    @Test fun nearBorderNamesTheNeighbourOnlyWhenCloseEnough() {
        val areas = listOf(west, east)
        val (other, m) = Areas.nearBorder(areas, 14.55, 121.0997)!!   // about 32 m from East
        assertEquals("East", other); assertEquals(32.0, m, 3.0)
        assertNull(Areas.nearBorder(areas, 14.55, 121.05))
        assertNull(Areas.nearBorder(areas, 14.55, 121.0990))          // about 108 m away
    }

    @Test fun barangayLineWarnsNearBorderUnlessAdminSetTheBarangay() {
        val areas = listOf(west, east)
        val near = at(14.55, 121.0997)
        val fmt = com.rescuecircle.ui.admin.reports.ReportCardFormat
        val warned = fmt.barangayLine(near, areas)
        assertEquals(true, warned.contains("Barangay: West")); assertEquals(true, warned.contains("from East"))
        val set = fmt.barangayLine(near.copy(barangay = "East"), areas)
        assertEquals(true, set.contains("Barangay: East (set by admin)")); assertEquals(false, set.contains("GPS may be off"))
        assertEquals("", fmt.barangayLine(near, emptyList()))
    }

    @Test fun anAdminWithABarangaySeesItsOwnAndTheOutsideCoverageOnes() {
        val areas = listOf(west, east)
        val inWest = at(14.55, 121.05); val inEast = at(14.55, 121.15); val outside = at(14.0, 120.0)
        assertEquals(true, Areas.visibleTo("West", areas, inWest))
        assertEquals(false, Areas.visibleTo("West", areas, inEast))        // another barangay's
        assertEquals(true, Areas.visibleTo("West", areas, outside))        // nobody's: stays visible
        assertEquals(true, Areas.visibleTo("west", areas, inWest))         // case does not matter
        assertEquals(true, Areas.visibleTo(null, areas, inEast))           // no barangay picked: everything
        assertEquals(false, Areas.visibleTo("West", areas, inWest.copy(barangay = "East")))   // an admin's own correction wins over GPS
    }

    @Test fun formatShowsPercentagesAndHourRanges() {
        assertEquals("25%", StatisticsFormat.pct(0.25)); assertEquals("—", StatisticsFormat.pct(null))
        assertEquals("1 PM – 2 PM", StatisticsFormat.hourLabel(13))
        assertEquals("11 PM – 12 AM", StatisticsFormat.hourLabel(23))
        assertEquals("12 AM – 1 AM", StatisticsFormat.hourLabel(0))
    }
}
