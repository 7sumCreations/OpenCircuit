package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.NapEdit
import io.github.opencircuit.ringkit.SleepEdit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words of the edit sheets: why a proposed edit cannot be saved, the limits, and what a save does for Health Connect. */
object SleepEditWords {

    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val DAY_AND_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm (EEE)", Locale.ENGLISH)

    /** The sentence under the pickers for a night edit that cannot be saved; limits are said as clock times in [zone]. */
    fun night(invalid: SleepEdit.Invalid, bounds: SleepEdit.Bounds, zone: ZoneId): String = when (invalid) {
        SleepEdit.Invalid.EndNotAfterStart -> "Wake time must be after bedtime."
        SleepEdit.Invalid.OnsetBeforeBedtime -> "Fell asleep can't be before In bed."
        SleepEdit.Invalid.WakeNotAfterOnset -> "Woke up must be after Fell asleep."
        SleepEdit.Invalid.StartBeforeEarliest -> "Bedtime can't be earlier than ${CLOCK.withZone(zone).format(bounds.earliest)}."
        SleepEdit.Invalid.EndAfterLatest -> "Wake time can't be later than ${CLOCK.withZone(zone).format(bounds.latest)}."
        is SleepEdit.Invalid.TooShort -> "That window is too short for a night."
        is SleepEdit.Invalid.TooLong -> "Time in bed can't be longer than ${invalid.maxMinutes / 60} h ${invalid.maxMinutes % 60} m."
    }

    /** The sentence under a nap's pickers for a window that cannot be saved. */
    fun nap(invalid: NapEdit.Invalid): String = when (invalid) {
        NapEdit.Invalid.EndNotAfterStart -> "A nap must end after it starts."
        is NapEdit.Invalid.TooShort -> "A nap must be at least ${invalid.minMinutes} minutes."
        is NapEdit.Invalid.TooLong -> "A nap can't be longer than ${invalid.maxHours} hours."
        NapEdit.Invalid.NotDaytime -> "A nap has to be during the day."
        NapEdit.Invalid.InFuture -> "A nap can't end in the future."
        NapEdit.Invalid.OverlapsNight -> "A nap can't overlap your main sleep."
        NapEdit.Invalid.OverlapsNap -> "A nap can't overlap another nap."
    }

    /** "You can edit between 21:30 (Sat) and 06:15 (Sun)." */
    fun boundsFooter(bounds: SleepEdit.Bounds, zone: ZoneId): String {
        val clock = DAY_AND_CLOCK.withZone(zone)
        return "You can edit between ${clock.format(bounds.earliest)} and ${clock.format(bounds.latest)}."
    }

    /** What a nap save does for Health Connect, by whether the app's Send to Health Connect switch is on. */
    fun napFooter(editing: Boolean, healthOn: Boolean): String = when {
        !healthOn -> "Health Connect is off; this nap stays in OpenCircuit until you turn it on."
        editing -> "Editing replaces this nap in Health Connect."
        else -> "Adding a nap records it as sleep in Health Connect."
    }

    /** What saving a night edit does for Health Connect, by whether the app's Send to Health Connect switch is on. */
    fun nightFooter(healthOn: Boolean): String =
        if (healthOn) "Saving replaces this night in Health Connect." else "Health Connect is off; this edit is queued and is written when you turn it on."

    const val NAP_RULES = "A nap is 15 minutes to 6 hours, during the day, and can't overlap your main sleep or another nap."
}
