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

    enum class Stage { ON_THE_WAY, ARRIVED, DONE }

    /** What one of our texts says: which step the responder is at, who they are (null when unnamed) and, on the way, the ETA like "about 8 min". */
    class Heard(val stage: Stage, val responder: String?, val eta: String?)

    private val ON_THE_WAY = Regex("""help is on the way(?:: ([^,]+))?, (about [^.]+?) away\. ResQLink""", RegexOption.IGNORE_CASE)
    private val ARRIVED = Regex("""help has arrived(?:: (\S+) is on scene)?\. ResQLink""", RegexOption.IGNORE_CASE)
    private val DONE = Regex("""your SOS is resolved(?: by (\S+))?\. Press SOS again if you still need help\. ResQLink""", RegexOption.IGNORE_CASE)

    /** The other end of [text]: null for any text that is not one of our replies. */
    fun parse(text: String): Heard? {
        ON_THE_WAY.find(text)?.let { return Heard(Stage.ON_THE_WAY, it.groupValues[1].trim().ifEmpty { null }, it.groupValues[2].trim()) }
        ARRIVED.find(text)?.let { return Heard(Stage.ARRIVED, it.groupValues[1].ifEmpty { null }, null) }
        DONE.find(text)?.let { return Heard(Stage.DONE, it.groupValues[1].ifEmpty { null }, null) }
        return null
    }

    private fun greeting(sender: String?) = sender?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) }

    /** The text for when the responder reaches the scene. */
    fun arrived(sender: String?, responder: String?): String =
        (greeting(sender)?.let { "$it, h" } ?: "H") + "elp has arrived" + (responder?.let { ": $it is on scene" } ?: "") + ". ResQLink"

    /** The text for when the responder marks the SOS done. */
    fun done(sender: String?, responder: String?): String =
        (greeting(sender)?.let { "$it, y" } ?: "Y") + "our SOS is resolved" + (responder?.let { " by $it" } ?: "") + ". Press SOS again if you still need help. ResQLink"

    /** [sender] is the person who sent the SOS, so the text says whose request it answers. */
    fun message(sender: String?, firstName: String?, etaSec: Double): String =
        (sender?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() && !it.equals("Unknown", ignoreCase = true) }?.let { "$it, h" } ?: "H") + "elp is on the way" + (firstName?.let { ": $it" } ?: "") + ", ${eta(etaSec)} away. ResQLink"
}
