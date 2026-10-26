package com.rescuecircle.ui.admin.reports

import com.rescuecircle.model.Statistics
import java.util.Locale

/** One block of the Statistics screen. */
data class StatsSection(val title: String, val lines: List<String>)

/** The wording of the Statistics screen, free of Android views so it can be tested. */
object StatisticsFormat {
    private fun pct(v: Double?) = v?.let { String.format(Locale.US, "%.0f%%", it * 100) } ?: "—"

    fun hourLabel(h: Int): String = hour(h)

    private fun hour(h: Int): String {
        val next = (h + 1) % 24
        fun label(x: Int) = "${if (x % 12 == 0) 12 else x % 12} ${if (x < 12) "AM" else "PM"}"
        return "${label(h)} – ${label(next)}"
    }

    fun sections(s: Statistics): List<StatsSection> {
        if (s.total == 0) return listOf(StatsSection("SUMMARY", listOf("No SOS or reports in this period.")))
        return listOfNotNull(
            StatsSection("SUMMARY", listOf(
                "${s.total} received · ${s.sosCount} SOS · ${s.reportCount} reports",
                "False-alarm rate: ${pct(s.falseAlarmRate)} of reporters reached",
                "Called back: ${pct(s.verifiedShare)} of all"
            )),
            StatsSection("CALL-BACK RESULTS", listOf(
                "Confirmed real: ${s.confirmed}",
                "False alarm: ${s.falseAlarms}",
                "No answer: ${s.noAnswer}",
                "Wrong number: ${s.wrongNumber}",
                "Not yet called: ${s.unverified}"
            )),
            s.byType.takeIf { it.isNotEmpty() }?.let { list ->
                StatsSection("BY INCIDENT TYPE", list.map { (t, n) -> "${t.emoji} ${t.displayName}: $n" })
            },
            s.busiestHour?.let { StatsSection("BUSIEST HOUR", listOf(hour(it))) },
            s.flaggedUsers.takeIf { it.isNotEmpty() }?.let { list ->
                StatsSection("REPEAT FALSE ALARMS", list.map { "${it.name}: ${it.falseAlarms} false alarms" })
            }
        )
    }
}
