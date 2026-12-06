package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.InMemoryKeyValues
import io.github.opencircuit.app.data.PrefsAppPrefs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The saved sleep schedule: off until the wearer turns it on, bed 22:30 and wake 06:30 until they
 * choose otherwise, kept by a second prefs object over the same storage (a relaunch), and a damaged
 * value reads as its OWN default only, so one bad value never changes the others. Times are typed
 * as literals (minutes since midnight written out) so a changed default fails here.
 */
class SleepSchedulePrefsTest {

    private val values = InMemoryKeyValues()
    private val prefs = PrefsAppPrefs(values)

    private val bedDefault = 22 * 60 + 30
    private val wakeDefault = 6 * 60 + 30

    @Test
    fun theScheduleIsOffWithTheDefaultTimesUntilTheWearerSetsOne() {
        assertEquals(SleepSchedule(enabled = false, bedMinutes = bedDefault, wakeMinutes = wakeDefault), prefs.sleepSchedule)
        assertFalse(prefs.sleepSchedule.enabled)
    }

    @Test
    fun aSavedScheduleSurvivesARelaunch() {
        assertTrue(prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60 + 15, wakeMinutes = 7 * 60 + 5)))

        // A second prefs object over the same storage is what the next launch builds.
        assertEquals(SleepSchedule(enabled = true, bedMinutes = 23 * 60 + 15, wakeMinutes = 7 * 60 + 5), PrefsAppPrefs(values).sleepSchedule)
        assertEquals(true, values.raw("sleep.schedule.enabled.v1"))
        assertEquals("23:15", values.raw("sleep.schedule.bed.v1"))
        assertEquals("07:05", values.raw("sleep.schedule.wake.v1"))
    }

    @Test
    fun aSaveThatFailsPartwayLeavesTheStoredScheduleAsItWas() {
        val before = SleepSchedule(enabled = false, bedMinutes = 21 * 60, wakeMinutes = 5 * 60)
        assertTrue(prefs.setSleepSchedule(before))
        values.failKeys = setOf("sleep.schedule.bed.v1")

        assertFalse(prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60)))

        assertEquals(before, PrefsAppPrefs(values).sleepSchedule, "the next launch reads the old schedule whole, never a mixture")
    }

    @Test
    fun aScheduleSavedOffKeepsItsTimes() {
        assertTrue(prefs.setSleepSchedule(SleepSchedule(enabled = false, bedMinutes = 21 * 60, wakeMinutes = 5 * 60 + 45)))

        assertEquals(SleepSchedule(enabled = false, bedMinutes = 21 * 60, wakeMinutes = 5 * 60 + 45), PrefsAppPrefs(values).sleepSchedule)
    }

    @Test
    fun aDamagedWakeTimeReadsAsTheWakeDefaultAndLeavesTheOthersAlone() {
        prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60))
        values.putRaw("sleep.schedule.wake.v1", "25:99")

        assertEquals(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = wakeDefault), prefs.sleepSchedule)
    }

    @Test
    fun aDamagedBedTimeReadsAsTheBedDefaultAndLeavesTheOthersAlone() {
        prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60))
        values.putRaw("sleep.schedule.bed.v1", 1350)

        assertEquals(SleepSchedule(enabled = true, bedMinutes = bedDefault, wakeMinutes = 7 * 60), prefs.sleepSchedule)
    }

    @Test
    fun everyShapeOfDamagedTimeReadsAsTheDefault() {
        for (damaged in listOf("", "6:30", "06:3", "06-30", "0630", "aa:bb", "24:00", "12:60", "-1:30", "06:30 ", "06:30:00")) {
            values.putRaw("sleep.schedule.wake.v1", damaged)
            assertEquals(wakeDefault, prefs.sleepSchedule.wakeMinutes, "wake \"$damaged\"")
        }
    }

    @Test
    fun theLastMinuteOfTheDayAndMidnightAreValidTimes() {
        values.putRaw("sleep.schedule.bed.v1", "23:59")
        values.putRaw("sleep.schedule.wake.v1", "00:00")

        assertEquals(SleepSchedule(enabled = false, bedMinutes = 23 * 60 + 59, wakeMinutes = 0), prefs.sleepSchedule)
    }

    @Test
    fun aDamagedSwitchReadsOffAndLeavesTheTimesAlone() {
        prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60))
        values.putRaw("sleep.schedule.enabled.v1", "true")

        assertEquals(SleepSchedule(enabled = false, bedMinutes = 23 * 60, wakeMinutes = 7 * 60), prefs.sleepSchedule)
    }

    @Test
    fun aFailedWriteIsReportedAndTheScheduleStaysAsItWas() {
        values.failWrites = true

        assertFalse(prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 7 * 60)))

        assertEquals(SleepSchedule(enabled = false, bedMinutes = bedDefault, wakeMinutes = wakeDefault), prefs.sleepSchedule)
    }

    @Test
    fun aTimeOutsideTheDayIsRefusedAndNothingIsWritten() {
        assertFalse(prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 24 * 60, wakeMinutes = 7 * 60)))
        assertFalse(prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = -1)))

        assertEquals(null, values.raw("sleep.schedule.enabled.v1"))
        assertEquals(null, values.raw("sleep.schedule.bed.v1"))
        assertEquals(null, values.raw("sleep.schedule.wake.v1"))
    }
}
