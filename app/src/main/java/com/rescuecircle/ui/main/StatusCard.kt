package com.rescuecircle.ui.main

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.SosStatus
import com.rescuecircle.model.SyncStatus
import com.rescuecircle.utils.ResponderText

/**
 * What the big status card on the user's home screen shows. Worked out in one place from the three
 * things that matter — is a responder on the way, is an SOS still waiting to be sent, is emergency
 * mode on — so the screen only has to draw it.
 */
data class StatusCard(
    val colorArgb: Int,
    val headline: String,
    val icon: Icon,
    val subtitle: String
) {
    enum class Icon { ALERT, CHECK, DIRECTIONS }

    /** A responder on the way, with their position if known. */
    data class Responder(val name: String, val location: String, val stage: ResponderText.Stage = ResponderText.Stage.ON_THE_WAY)

    companion object {
        const val BLUE = 0xFF1976D2.toInt()
        const val AMBER = 0xFFE65100.toInt()
        const val RED = 0xFFB71C1C.toInt()
        const val GREEN = 0xFF1B5E20.toInt()
        const val TEAL = 0xFF00796B.toInt()
        /** What the card calls a responder the text did not name. */
        const val A_RESPONDER = "A responder"

        /**
         * Priority: a responder on the way; then an SOS that hasn't reached the server yet (the
         * card must not look like a delivered SOS); then emergency mode; otherwise all clear —
         * mentioning any report still waiting to send.
         */
        fun from(sync: SyncStatus, emergencyMode: Boolean, responder: Responder?): StatusCard = when {
            responder?.stage == ResponderText.Stage.ARRIVED -> StatusCard(TEAL, "Responder On Scene", Icon.CHECK, "${responder.name} is at your location")
            responder?.stage == ResponderText.Stage.DONE -> StatusCard(GREEN, "SOS Resolved", Icon.CHECK,
                (if (responder.name == A_RESPONDER) "Completed" else "Completed by ${responder.name}") + " · press SOS again if you still need help")
            responder != null -> StatusCard(
                BLUE, "Incoming Responder", Icon.DIRECTIONS,
                if (responder.location.isNotBlank()) "${responder.name} · ${responder.location}" else responder.name
            )
            sync.hasPendingSos -> StatusCard(AMBER, sync.sosHeadline(), Icon.ALERT, sync.detail())
            emergencyMode -> StatusCard(RED, "SOS Active", Icon.ALERT, "Emergency mode is ON — stay safe")
            else -> StatusCard(
                GREEN, "All Clear", Icon.CHECK,
                // Reports waiting to send don't change the SOS state, but must not go unmentioned
                if (sync.hasPending) sync.detail() else "Last updated: just now"
            )
        }
    }
}

/** What to do when the server reports the user's own SOS status. */
object SosStatusReaction {

    sealed class Action {
        /** Someone is coming: show them. */
        class ShowResponder(val responder: StatusCard.Responder) : Action()
        /** Still waiting for a responder: emergency mode on. */
        object EmergencyOn : Action()
        /** Nothing open on the server: emergency mode off and the SOS pin and trail cleared. */
        object AllClear : Action()
        /** Nothing open on the server, but an SOS is still in the offline queue, so it isn't over. */
        object KeepPending : Action()
    }

    fun of(status: SosStatus, hasPendingSos: Boolean): Action = when (status) {
        is SosStatus.Responding -> Action.ShowResponder(StatusCard.Responder(
            status.responderName,
            status.responderLat?.let { la -> status.responderLon?.let { lo -> PlaceLabel.ofBundledOrCoordinates(la, lo) } }.takeIf { status.hasPosition } ?: ""
        ))
        SosStatus.Pending -> Action.EmergencyOn
        // An SOS still in the offline queue isn't on the server yet, so the server saying
        // "no open requests" must not flip the card back to All Clear
        SosStatus.AllClear -> if (hasPendingSos) Action.KeepPending else Action.AllClear
    }
}
