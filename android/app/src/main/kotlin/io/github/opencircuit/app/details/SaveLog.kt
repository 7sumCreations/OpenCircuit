package io.github.opencircuit.app.details

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * What the wearer saved on the Sleep tab, or changed in the sleep schedule on Settings. Never a
 * value: the kind and the time are all a line says.
 */
enum class SaveKind { NIGHT_EDITED, NAP_ADDED, NAP_EDITED, RATED, SCHEDULE_CHANGED }

/**
 * One save: its [kind], when it was made and, for a save Health Connect is to hold, whether the
 * Send to Health Connect switch was off, so the write waits ([queuedForHealth]).
 */
data class SaveEvent(val kind: SaveKind, val at: Instant, val queuedForHealth: Boolean = false)

/**
 * The saves made since the app started, newest last, the last [kept] of them: what Connection
 * details and Copy say about the wearer's own edits. Held in memory only; it carries no value.
 */
class SaveLog(private val kept: Int = KEPT) {
    private val events = MutableStateFlow<List<SaveEvent>>(emptyList())

    /** The saves made, oldest first. */
    val saves: StateFlow<List<SaveEvent>> = events.asStateFlow()

    /** Notes a save. */
    fun record(event: SaveEvent) = events.update { (it + event).takeLast(kept) }

    private companion object {
        const val KEPT = 20
    }
}
