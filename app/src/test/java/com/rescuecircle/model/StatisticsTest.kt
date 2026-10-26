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

    @Test fun formatSaysWhenThereIsNothing() {
        val s = Statistics.from(emptyList(), emptyList(), StatsPeriod.TODAY, now, zone)
        assertEquals("No SOS or reports in this period.", StatisticsFormat.sections(s).single().lines.single())
    }
}
