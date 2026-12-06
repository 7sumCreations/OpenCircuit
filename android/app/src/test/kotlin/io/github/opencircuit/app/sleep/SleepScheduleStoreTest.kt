package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.InMemoryKeyValues
import io.github.opencircuit.app.data.PrefsAppPrefs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The live sleep schedule the Settings card edits and the Sleep tab's notices read: it starts from
 * what is saved, a change is shown only once it is saved (a write that fails leaves the schedule
 * as it was and says so), and a change to the same value saves nothing.
 */
class SleepScheduleStoreTest {

    private val values = InMemoryKeyValues()
    private val logged = mutableListOf<String>()

    private fun store() = SleepScheduleStore(PrefsAppPrefs(values), log = { logged += it })

    @Test
    fun itStartsOffWithTheDefaultTimes() {
        assertEquals(SleepSchedule(enabled = false, bedMinutes = 22 * 60 + 30, wakeMinutes = 6 * 60 + 30), store().schedule.value)
    }

    @Test
    fun itStartsFromWhatWasSaved() {
        PrefsAppPrefs(values).setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60))

        assertEquals(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60), store().schedule.value)
    }

    @Test
    fun eachChangeIsSavedAndShownAndSurvivesARelaunch() {
        val store = store()

        assertTrue(store.setEnabled(true))
        assertTrue(store.setBed(23 * 60 + 10))
        assertTrue(store.setWake(7 * 60 + 20))

        val expected = SleepSchedule(enabled = true, bedMinutes = 23 * 60 + 10, wakeMinutes = 7 * 60 + 20)
        assertEquals(expected, store.schedule.value)
        assertEquals(expected, store().schedule.value, "a new store over the same storage reads the saved schedule")
    }

    @Test
    fun aChangeThatCouldNotBeSavedIsNotShownAndIsReported() {
        val store = store()
        values.failWrites = true

        assertFalse(store.setEnabled(true))

        assertFalse(store.schedule.value.enabled, "an unsaved ON would be gone at the next launch")
        assertEquals(1, logged.size)
    }

    @Test
    fun aTimeOutsideTheDayIsRefusedAndTheScheduleStays() {
        val store = store()

        assertFalse(store.setBed(24 * 60))
        assertFalse(store.setWake(-1))

        assertEquals(SleepSchedule(), store.schedule.value)
    }

    @Test
    fun theSameValueSavesNothing() {
        val store = store()
        store.setBed(23 * 60)
        values.failWrites = true

        assertTrue(store.setBed(23 * 60), "nothing to write, so a failing disk is not reached")
        assertTrue(logged.isEmpty())
    }
}
