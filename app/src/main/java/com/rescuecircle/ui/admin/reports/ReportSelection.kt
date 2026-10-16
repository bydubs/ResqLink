package com.rescuecircle.ui.admin.reports

/** The multi-select state of the Reports list: off until a long press, and off again when nothing is left selected. */
class ReportSelection {
    var active = false
        private set
    private val ids = mutableSetOf<String>()

    val count: Int get() = ids.size

    fun isSelected(id: String) = id in ids

    /** The ids selected right now. */
    fun selected(): Set<String> = ids.toSet()

    /** Turns selection on with [id] as the first pick. */
    fun enter(id: String) {
        active = true
        ids.clear()
        ids.add(id)
    }

    /** Picks or unpicks [id]; selection ends by itself when the last one is unpicked. */
    fun toggle(id: String) {
        if (!ids.remove(id)) ids.add(id)
        if (ids.isEmpty()) active = false
    }

    fun exit() {
        active = false
        ids.clear()
    }
}
