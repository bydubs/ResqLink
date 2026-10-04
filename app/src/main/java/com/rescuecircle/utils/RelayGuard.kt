package com.rescuecircle.utils

/**
 * Limits how many SOS messages this phone will relay to Firestore on behalf of other people.
 *
 * An SMS or link can claim to be from anyone, and the rules can't tell a real relay from a fake
 * one, so without a limit one number (or a retried or looping message) could flood the admin
 * dashboard. Per sender, a relay is skipped when it repeats the same position within the window,
 * or when that sender has already had [maxPerSender] relayed within it; and there is an overall
 * cap across all senders. It limits abuse; it does not prove a sender is genuine.
 */
class RelayGuard(
    private val maxPerSender: Int = 3,
    private val maxTotal: Int = 20,
    private val windowMs: Long = 10 * 60_000L
) {
    private class Entry(val at: Long, val fingerprint: String)

    private val bySender = HashMap<String, ArrayDeque<Entry>>()
    private val all = ArrayDeque<Long>()

    /**
     * True if a relay from [sender] for [fingerprint] (e.g. its coordinates) may go ahead at
     * [now]; if so it is recorded. Thread-safe — SMS and link handlers run on different threads.
     */
    @Synchronized
    fun tryRelay(sender: String, fingerprint: String, now: Long): Boolean {
        while (all.isNotEmpty() && now - all.first() >= windowMs) all.removeFirst()
        val mine = bySender.getOrPut(sender) { ArrayDeque() }
        while (mine.isNotEmpty() && now - mine.first().at >= windowMs) mine.removeFirst()
        if (mine.isEmpty()) bySender.remove(sender)

        if (mine.any { it.fingerprint == fingerprint }) return false   // same message again
        if (mine.size >= maxPerSender || all.size >= maxTotal) return false

        if (!bySender.containsKey(sender)) bySender[sender] = mine
        mine.addLast(Entry(now, fingerprint))
        all.addLast(now)
        return true
    }

    companion object {
        /** Shared by the SMS receiver and the SOS link screen. */
        val shared = RelayGuard()

        /** A stable text for "this position" so repeats of the same SOS are recognised. */
        fun fingerprint(lat: Double, lon: Double): String = "%.4f,%.4f".format(java.util.Locale.US, lat, lon)
    }
}
