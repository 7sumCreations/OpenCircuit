package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.InMemoryKeyValues
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.details.ConnectionDetailsPresenter
import io.github.opencircuit.app.details.DetailsInput
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.details.SaveLog
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every change of the sleep schedule leaves ONE line in Connection details and in the text Copy
 * puts on the clipboard: the kind (sleep schedule changed) and the phone's local time, and no
 * value (not the switch, not a time). A change that was not saved, or that changed nothing, leaves
 * none. Both surfaces are read here.
 */
class SleepScheduleLinesTest {

    // A phone two hours ahead of UTC: the line must read local time, not UTC.
    private val zone = ZoneOffset.ofHours(2)
    private val values = InMemoryKeyValues()
    private val log = SaveLog()
    private var now = Instant.parse("2026-12-06T12:05:00Z")

    private fun store() = SleepScheduleStore(PrefsAppPrefs(values), log = {}, record = log::record, wallClock = { now })

    private fun details() = ConnectionDetailsPresenter.present(DetailsInput(zone = zone, saves = log.saves.value))

    private fun row(): String = details().rows.single { it.label == "Edits saved" }.value

    @Test
    fun aChangeLeavesOneLineWithItsKindAndItsLocalTimeOnScreenAndInCopy() {
        store().setEnabled(true)

        assertEquals(listOf(SaveKind.SCHEDULE_CHANGED), log.saves.value.map { it.kind })
        assertEquals("2026-12-06 14:05 · sleep schedule changed", row())
        assertTrue("Edits saved: 2026-12-06 14:05 · sleep schedule changed" in details().copyText, details().copyText)
    }

    @Test
    fun eachOfTheThreeSettingsLeavesItsOwnLine() {
        val store = store()

        store.setEnabled(true)
        now = now.plusSeconds(60)
        store.setBed(23 * 60)
        now = now.plusSeconds(60)
        store.setWake(7 * 60)

        assertEquals(3, log.saves.value.size)
        assertEquals(
            "2026-12-06 14:07 · sleep schedule changed; 2026-12-06 14:06 · sleep schedule changed; 2026-12-06 14:05 · sleep schedule changed",
            row(),
        )
    }

    @Test
    fun theLineNeverCarriesAValue() {
        val store = store()
        store.setBed(23 * 60 + 41)
        store.setEnabled(true)

        // Two changes at 14:05 local: each line is the date, the time and the words, and nothing of the schedule (not 23:41, not on).
        assertEquals("2026-12-06 14:05 · sleep schedule changed; 2026-12-06 14:05 · sleep schedule changed", row())
    }

    @Test
    fun aChangeToTheSameValueLeavesNoLine() {
        val store = store()
        store.setEnabled(false)
        store.setBed(22 * 60 + 30)

        assertEquals(emptyList(), log.saves.value)
        assertEquals("none since the app started", row())
    }

    @Test
    fun aChangeThatCouldNotBeSavedLeavesNoLine() {
        val store = store()
        values.failWrites = true

        store.setEnabled(true)
        store.setBed(24 * 60)

        assertEquals(emptyList(), log.saves.value)
    }

    @Test
    fun aScheduleChangeIsNeverQueuedForHealthConnect() {
        store().setEnabled(true)

        assertFalse(log.saves.value.single().queuedForHealth, "the schedule is not health data")
        assertFalse("Health Connect" in row(), row())
    }
}
