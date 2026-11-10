package com.rescuecircle.model

/**
 * The result of an admin calling the reporter back to check a report or SOS is real, stored in
 * the `verification` field. A document with no value has not been called yet ([UNVERIFIED]).
 * Verifying never blocks the response; it only records what the call found.
 */
enum class Verification(val raw: String, val displayName: String) {
    UNVERIFIED("unverified", "Not verified"),
    CONFIRMED("confirmed", "Confirmed real"),
    FALSE_ALARM("false_alarm", "False alarm"),
    UNREACHABLE("unreachable", "No answer"),
    WRONG_NUMBER("wrong_number", "Wrong number");

    /** One line saying what the result means, under its name in a filter menu. */
    val blurb: String get() = when (this) {
        CONFIRMED -> "The caller said it was real"
        FALSE_ALARM -> "Nothing was wrong"
        UNREACHABLE -> "Nobody picked up"
        WRONG_NUMBER -> "The number was not theirs"
        UNVERIFIED -> "No call-back yet"
    }

    /** An admin has recorded a call outcome. */
    val isVerified: Boolean get() = this != UNVERIFIED

    companion object {
        /** Outcomes an admin can record after a call, in the order the picker lists them. */
        val outcomes: List<Verification> get() = entries.filter { it.isVerified }

        /** Missing or unrecognized values read as [UNVERIFIED]. */
        fun fromRaw(raw: String?): Verification =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: UNVERIFIED
    }
}
