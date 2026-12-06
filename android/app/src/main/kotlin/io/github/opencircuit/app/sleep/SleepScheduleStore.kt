package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.data.AppPrefs
import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The wearer's sleep schedule as the app holds it: what Settings edits and the Sleep tab's notices
 * read. It starts from the saved choice ([AppPrefs.sleepSchedule]) and a change shows only once it
 * is saved, so what is on screen is what the next launch will read; a change that could not be
 * saved leaves the schedule as it was.
 */
class SleepScheduleStore(
    private val prefs: AppPrefs,
    private val log: (String) -> Unit,
    /** Hears each change that was saved: Connection details and Copy say the kind and the time. */
    private val record: (SaveEvent) -> Unit = {},
    private val wallClock: () -> Instant = Instant::now,
) {
    private val current = MutableStateFlow(prefs.sleepSchedule)

    /** The schedule as it is now. */
    val schedule: StateFlow<SleepSchedule> = current.asStateFlow()

    /** Turns the schedule [on] or off; false when the choice could not be saved. */
    fun setEnabled(on: Boolean): Boolean = change { it.copy(enabled = on) }

    /** Sets the bedtime to [minutes] since local midnight; false when it is not a time of day or could not be saved. */
    fun setBed(minutes: Int): Boolean = change { it.copy(bedMinutes = minutes) }

    /** Sets the wake time to [minutes] since local midnight; false when it is not a time of day or could not be saved. */
    fun setWake(minutes: Int): Boolean = change { it.copy(wakeMinutes = minutes) }

    private fun change(edit: (SleepSchedule) -> SleepSchedule): Boolean {
        val next = edit(current.value)
        if (next == current.value) return true
        if (!prefs.setSleepSchedule(next)) {
            log("Could not save the sleep schedule")
            return false
        }
        current.value = next
        // The kind and the time only: what the schedule was changed to is never written down.
        record(SaveEvent(SaveKind.SCHEDULE_CHANGED, wallClock()))
        return true
    }
}
