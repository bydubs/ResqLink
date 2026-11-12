package com.rescuecircle.model

/**
 * Whether the things this phone has created (SOS requests, incident reports) have reached the
 * server yet, and if not, why not. Built from the offline queue and the connection so the screen
 * can say "not sent yet" instead of implying everything is fine.
 */
data class SyncStatus(
    val pendingSos: Int,
    val pendingReports: Int,
    val online: Boolean,
    /** The last upload attempt failed even though a connection existed (server error, flaky link). */
    val lastAttemptFailed: Boolean = false,
    /** Seconds until the next automatic retry, when one is scheduled. */
    val retryInSec: Long? = null,
    /** The waiting SOS also went out by text, so people were told even though it is not on the server yet. */
    val sosTexted: Boolean = false
) {
    enum class State {
        /** Nothing waiting. */
        SYNCED,
        /** Something is waiting and there is no connection; it will go as soon as there is one. */
        WAITING_FOR_NETWORK,
        /** Online and uploading. */
        SENDING,
        /** Online but the last attempt failed; trying again on a timer. */
        RETRYING
    }

    val hasPending: Boolean get() = pendingSos + pendingReports > 0
    val hasPendingSos: Boolean get() = pendingSos > 0

    val state: State get() = when {
        !hasPending -> State.SYNCED
        !online -> State.WAITING_FOR_NETWORK
        lastAttemptFailed -> State.RETRYING
        else -> State.SENDING
    }

    /** Big text for the status card while an SOS is waiting. */
    fun sosHeadline(): String = when (state) {
        State.SENDING -> "Sending SOS…"
        else -> if (sosTexted) "SOS Sent by SMS" else "SOS Not Sent Yet"
    }

    /** What is waiting and what happens next, e.g. "1 SOS waiting · will send when you're online". */
    fun detail(): String {
        val what = waitingText()
        return when (state) {
            State.SYNCED -> ""
            State.WAITING_FOR_NETWORK -> "$what · " + if (sosTexted) "texted, will upload when you're online" else "saved on this phone, will send when you're online"
            State.SENDING -> "$what · uploading now"
            State.RETRYING -> "$what · couldn't reach the server" +
                (retryInSec?.let { ", retrying in ${it.coerceAtLeast(0)} s" } ?: ", retrying")
        }
    }

    /** "1 SOS and 2 reports waiting", "3 reports waiting", … */
    fun waitingText(): String {
        val sos = pendingSos.takeIf { it > 0 }?.let { if (it == 1) "1 SOS" else "$it SOS alerts" }
        val reports = pendingReports.takeIf { it > 0 }?.let { if (it == 1) "1 report" else "$it reports" }
        return listOfNotNull(sos, reports).joinToString(" and ") + " waiting"
    }
}
