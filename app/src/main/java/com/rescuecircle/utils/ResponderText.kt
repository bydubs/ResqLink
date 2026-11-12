package com.rescuecircle.utils

import com.rescuecircle.model.Report
import com.rescuecircle.model.SosSource

/** The text that tells the sender of an SOS, who may be offline, that a responder is coming. */
object ResponderText {
    /** Only an SOS that came in by text is filed under its sender's phone number; any other has no number to text. */
    fun numberFor(report: Report): String? = report.userId?.takeIf { id ->
        report.source == SosSource.SMS.raw && id.all { it.isDigit() || it in "+ ()-" } && id.count { it.isDigit() } in 10..13
    }

    /** "about 8 min", "about 1 hr 5 min": rounded up, never under a minute. */
    fun eta(etaSec: Double): String {
        val min = Math.ceil(etaSec / 60.0).toInt().coerceAtLeast(1)
        return when {
            min < 60 -> "about $min min"
            min % 60 == 0 -> "about ${min / 60} hr"
            else -> "about ${min / 60} hr ${min % 60} min"
        }
    }

    /** [sender] is the person who sent the SOS, so the text says whose request it answers. */
    fun message(sender: String?, firstName: String?, etaSec: Double): String =
        (sender?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) }?.let { "$it, h" } ?: "H") + "elp is on the way" + (firstName?.let { ": $it" } ?: "") + ", ${eta(etaSec)} away. ResQLink"
}
