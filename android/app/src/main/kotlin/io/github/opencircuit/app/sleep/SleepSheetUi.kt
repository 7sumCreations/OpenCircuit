package io.github.opencircuit.app.sleep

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
    ) : SleepSheetUi
}
