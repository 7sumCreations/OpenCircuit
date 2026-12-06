package io.github.opencircuit.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The activity and the app container are Android code that never runs on the JVM, so the few lines
 * that connect the one live sleep schedule are checked on the source: the Settings screen and the
 * Sleep tab are handed the SAME schedule object (a change in Settings reaches the Sleep tab's
 * notices), and a change is recorded in the log Connection details and Copy read.
 */
class SleepScheduleGlueSourceTest {

    private val activity = File("src/main/kotlin/io/github/opencircuit/app/MainActivity.kt").readText()
    private val container = File("src/main/kotlin/io/github/opencircuit/app/AppContainer.kt").readText()

    /** The text of the `<name>(` call that starts at the first `<name>(` in the activity, up to its matching bracket. */
    private fun call(name: String): String {
        val start = activity.indexOf("$name(")
        assertTrue(start >= 0, "MainActivity never builds $name")
        var depth = 0
        for (i in start + name.length until activity.length) {
            when (activity[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return activity.substring(start, i + 1)
            }
        }
        error("unbalanced call to $name")
    }

    @Test
    fun theSleepTabAndSettingsReadTheOneScheduleTheContainerHolds() {
        assertTrue("schedule = container.sleepSchedule.schedule" in call("SleepViewModel"), "the Sleep tab's notices read the live schedule")
        assertTrue("schedule = container.sleepSchedule" in call("SettingsViewModel"), "Settings edits the same one")
        assertEquals(1, Regex("""SleepScheduleStore\(""").findAll(container).count(), "one store for the process")
    }

    @Test
    fun aScheduleChangeIsRecordedInTheLogConnectionDetailsAndCopyRead() {
        val build = container.substringAfter("val sleepSchedule").substringBefore("\n\n")
        assertTrue("saveLog" in build, "the store is given the save log to record into: $build")
        assertTrue("saves = saveLog.saves" in container, "Connection details reads the same log")
    }
}
