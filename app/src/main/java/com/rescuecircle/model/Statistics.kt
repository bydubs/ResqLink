package com.rescuecircle.model

import java.util.Calendar
import java.util.TimeZone

/** The time window the Statistics screen counts. [TODAY] is the daily report. */
enum class StatsPeriod(val label: String) {
    TODAY("Today"), WEEK("7 days"), MONTH("30 days"), ALL("All time");

    /** Start of the window in epoch ms; 0 for [ALL]. Days begin at midnight in [zone]. */
    fun startMs(now: Long, zone: TimeZone = Statistics.MANILA): Long {
        val days = when (this) { TODAY -> 0; WEEK -> 6; MONTH -> 29; ALL -> return 0L }
        return Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -days)
        }.timeInMillis
    }
}

/** A reporter who has been marked as a false alarm more than once. */
data class FlaggedUser(val userId: String, val name: String, val falseAlarms: Int)

/**
 * What the Statistics screen shows for one period, counted from the verification results admins
 * recorded after calling reporters back. Pure counting over [Report]s so it can be unit-tested.
 */
data class Statistics(
    val total: Int,
    val sosCount: Int,
    val reportCount: Int,
    val confirmed: Int,
    val falseAlarms: Int,
    val noAnswer: Int,
    val wrongNumber: Int,
    val unverified: Int,
    /** Most reports first; incident reports only (an SOS has no type). */
    val byType: List<Pair<IncidentType, Int>>,
    /** Hour of day (0-23, Manila time) with the most reports, or null when there are none. */
    val busiestHour: Int?,
    val flaggedUsers: List<FlaggedUser>
) {
    /** Share of reached reporters (confirmed or false alarm) who were a false alarm, 0..1; null if nobody was reached. */
    val falseAlarmRate: Double?
        get() = (confirmed + falseAlarms).takeIf { it > 0 }?.let { falseAlarms.toDouble() / it }

    /** Share of all reports that have had a call-back outcome recorded, 0..1; null when empty. */
    val verifiedShare: Double?
        get() = total.takeIf { it > 0 }?.let { (it - unverified).toDouble() / it }

    companion object {
        val MANILA: TimeZone = TimeZone.getTimeZone("Asia/Manila")
        /** Repeat offenders start at this many false alarms. */
        const val FLAG_AT = 2

        /**
         * One [Statistics] per area that has something in [period], busiest first, so barangays can be
         * compared. A report with no location belongs to no area and is left out.
         */
        fun byArea(
            areas: List<AreaBorder>, sos: List<Report>, reports: List<Report>, period: StatsPeriod,
            now: Long = System.currentTimeMillis(), zone: TimeZone = MANILA
        ): List<Pair<String, Statistics>> =
            (areas.map { it.name } + Areas.OUTSIDE)
                .map { name ->
                    name to from(
                        sos.filter { Areas.matches(areas, name, it) },
                        reports.filter { Areas.matches(areas, name, it) }, period, now, zone)
                }
                .filter { it.second.total > 0 }
                .sortedByDescending { it.second.total }

        fun from(
            sos: List<Report>, reports: List<Report>, period: StatsPeriod,
            now: Long = System.currentTimeMillis(), zone: TimeZone = MANILA
        ): Statistics {
            val start = period.startMs(now, zone)
            val inRange = (sos + reports).filter { it.timestamp >= start }
            val counts = inRange.groupingBy { it.verification }.eachCount()

            val hours = inRange.filter { it.timestamp > 0 }.groupingBy {
                Calendar.getInstance(zone).apply { timeInMillis = it.timestamp }.get(Calendar.HOUR_OF_DAY)
            }.eachCount()

            val flagged = inRange.filter { it.verification == Verification.FALSE_ALARM && it.userId != null }
                .groupBy { it.userId!! }
                .filter { it.value.size >= FLAG_AT }
                .map { (id, list) ->
                    FlaggedUser(id, list.firstNotNullOfOrNull { it.userName?.takeIf(String::isNotBlank) } ?: id, list.size)
                }
                .sortedByDescending { it.falseAlarms }

            return Statistics(
                total = inRange.size,
                sosCount = inRange.count { it.isSos },
                reportCount = inRange.count { !it.isSos },
                confirmed = counts[Verification.CONFIRMED] ?: 0,
                falseAlarms = counts[Verification.FALSE_ALARM] ?: 0,
                noAnswer = counts[Verification.UNREACHABLE] ?: 0,
                wrongNumber = counts[Verification.WRONG_NUMBER] ?: 0,
                unverified = counts[Verification.UNVERIFIED] ?: 0,
                byType = inRange.filter { !it.isSos }.groupingBy { it.type ?: IncidentType.OTHER }.eachCount()
                    .toList().sortedByDescending { it.second },
                busiestHour = hours.maxByOrNull { it.value }?.key,
                flaggedUsers = flagged
            )
        }
    }
}
