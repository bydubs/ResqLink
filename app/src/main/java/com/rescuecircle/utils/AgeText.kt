package com.rescuecircle.utils

/** How long ago something happened, in the short forms the admin screens use. */
object AgeText {
    /** "45s", "12m", "3h". */
    fun short(ageMs: Long): String = when {
        ageMs < 60_000     -> "${ageMs / 1000}s"
        ageMs < 3_600_000  -> "${ageMs / 60_000}m"
        else               -> "${ageMs / 3_600_000}h"
    }

    /** "45s ago", "12m ago", "3h ago". */
    fun ago(ageMs: Long): String = short(ageMs) + " ago"
}
