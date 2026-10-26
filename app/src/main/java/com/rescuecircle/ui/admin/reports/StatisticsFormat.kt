package com.rescuecircle.ui.admin.reports

import java.util.Locale

/** The wording of the Statistics screen, free of Android views so it can be tested. */
object StatisticsFormat {
    /** "25%" for 0.25, or a dash when there is nothing to divide. */
    fun pct(v: Double?) = v?.let { String.format(Locale.US, "%.0f%%", it * 100) } ?: "—"

    /** "1 PM – 2 PM" for hour 13. */
    fun hourLabel(h: Int): String {
        val next = (h + 1) % 24
        fun label(x: Int) = "${if (x % 12 == 0) 12 else x % 12} ${if (x < 12) "AM" else "PM"}"
        return "${label(h)} – ${label(next)}"
    }
}
