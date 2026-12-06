package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import java.time.Instant
import java.time.ZoneId

/**
 * A sheet open over the Sleep tab. It holds what the sheet was opened with (the offered limits, the
 * times to start from); the times the wearer is choosing live in the sheet until Save.
 */
sealed interface SleepSheetUi {

    /**
     * Editing the night keyed [night]: [opened] is what the edit was offered (limits and where its
     * base comes from), [initial] the times the night shows now. [error] is a sentence from the
     * last save that failed; [saving] is true from the Save tap until the store answers.
     */
    data class EditNight(
        val night: Instant,
        val opened: SleepEditSource.Sheet,
        val initial: SleepEdit.Times,
        val zone: ZoneId,
        val error: String? = null,
        val saving: Boolean = false,
        /** The Send to Health Connect switch as it was when the sheet opened, for the footer. */
        val healthOn: Boolean = false,
    ) : SleepSheetUi

    /**
     * Adding a nap ([editing] null) or editing the one the store knows as [editing]. The window
     * starts at [initialStart]..[initialEnd]; it is judged against the night [night] (the shown
     * night's in-bed window, null when it has none), the day's [otherNaps] and [now]. [healthOn]
     * is the Send to Health Connect switch as it was when the sheet opened, for the footer.
     */
    data class Nap(
        val editing: Instant?,
        val initialStart: Instant,
        val initialEnd: Instant,
        val zone: ZoneId,
        val night: DateInterval?,
        val otherNaps: List<DateInterval>,
        val now: Instant,
        val healthOn: Boolean,
        val error: String? = null,
        val saving: Boolean = false,
    ) : SleepSheetUi
}
