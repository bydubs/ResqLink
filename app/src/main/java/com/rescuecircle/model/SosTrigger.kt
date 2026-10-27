package com.rescuecircle.model

/**
 * How an SOS reached the admins, for the Reports screen's SOS dropdown. An SOS carries no explicit
 * trigger, so it is read from what is stored: an SOS that was saved for someone else (by SMS or link)
 * has a source, and one sent from the phone carries the reason the app gave it.
 */
enum class SosTrigger(val label: String, val blurb: String) {
    PRESSED("SOS pressed", "Sent with the SOS button"),
    SHAKE("Shake SOS", "Triggered by shaking the phone"),
    SMS_FALLBACK("SOS SMS fallback", "Came in by text message or link");

    /** Whether [report], an SOS, was sent this way. The SMS fallback wins over the reason the text carried. */
    fun matches(report: Report): Boolean {
        if (!report.isSos) return false
        val viaSms = report.source == SosSource.SMS.raw || report.source == SosSource.DEEP_LINK.raw
        if (this == SMS_FALLBACK) return viaSms
        if (viaSms) return false
        val reason = report.description.orEmpty()
        return when (this) {
            PRESSED -> reason.contains(PRESSED_REASON, ignoreCase = true)
            SHAKE -> reason.contains(SHAKE_REASON, ignoreCase = true)
            SMS_FALLBACK -> false
        }
    }

    companion object {
        /** The reasons LocationService stores; matching on these keeps the filter in step with it. */
        const val PRESSED_REASON = "SOS has been pressed"
        const val SHAKE_REASON = "SHAKE SOS!"
    }
}
