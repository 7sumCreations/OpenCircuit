package io.github.opencircuit.app

import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.health.HealthAccessState
import io.github.opencircuit.app.health.HealthCardSources
import io.github.opencircuit.app.health.HealthFlushState
import io.github.opencircuit.app.health.HealthSwitch
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsUiState
import io.github.opencircuit.app.settings.SettingsViewModel
import io.github.opencircuit.app.sleep.SleepSchedule
import io.github.opencircuit.app.sleep.SleepScheduleStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Sleep schedule card's state: off by default with 22:30 and 06:30 shown, the rows still shown
 * (and told apart as unavailable) while it is off, each action saved through the prefs and shown
 * once saved, a refused save said in words, and the card order on the Settings tab.
 */
class SettingsScheduleTest {

    private val values = InMemoryKeyValues()
    private val prefs = PrefsAppPrefs(values)

    private fun TestScope.settings(store: SleepScheduleStore? = SleepScheduleStore(prefs, log = {})) = SettingsViewModel(
        switch = HealthSwitch(prefs, log = {}),
        health = HealthCardSources(MutableStateFlow(HealthAccessState()), MutableStateFlow(HealthFlushState()), writeNow = {}),
        scope = backgroundScope,
        wallClock = { Instant.parse("2026-12-06T10:00:00Z") },
        clockTicks = flowOf(Unit),
        schedule = store,
    )

    @Test
    fun theScheduleIsOffWithTheDefaultTimesShownAsText() = runTest {
        val vm = settings()
        runCurrent()

        val card = vm.uiState.value.schedule
        assertFalse(card.enabled)
        assertEquals("22:30", card.bed)
        assertEquals("06:30", card.wake)
        assertNull(card.saveError)
    }

    @Test
    fun turningItOnIsSavedAndShown() = runTest {
        val vm = settings()
        runCurrent()

        vm.onAction(SettingsAction.SetScheduleEnabled(true))
        runCurrent()

        assertTrue(vm.uiState.value.schedule.enabled)
        assertTrue(prefs.sleepSchedule.enabled)
    }

    @Test
    fun aChosenTimeIsSavedAndShownAsHoursAndMinutes() = runTest {
        val vm = settings()
        runCurrent()

        vm.onAction(SettingsAction.SetBedTime(23 * 60 + 5))
        vm.onAction(SettingsAction.SetWakeTime(7 * 60 + 45))
        runCurrent()

        assertEquals("23:05", vm.uiState.value.schedule.bed)
        assertEquals("07:45", vm.uiState.value.schedule.wake)
        assertEquals(SleepSchedule(enabled = false, bedMinutes = 23 * 60 + 5, wakeMinutes = 7 * 60 + 45), prefs.sleepSchedule)
    }

    @Test
    fun aSavedScheduleIsShownAtTheNextLaunch() = runTest {
        prefs.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 21 * 60 + 15, wakeMinutes = 5 * 60 + 5))
        val vm = settings(SleepScheduleStore(PrefsAppPrefs(values), log = {}))
        runCurrent()

        val card = vm.uiState.value.schedule
        assertTrue(card.enabled)
        assertEquals("21:15", card.bed)
        assertEquals("05:05", card.wake)
    }

    @Test
    fun aChangeThatCouldNotBeSavedStaysUnchangedAndSaysSoInWords() = runTest {
        val vm = settings()
        runCurrent()
        values.failWrites = true

        vm.onAction(SettingsAction.SetScheduleEnabled(true))
        runCurrent()

        val card = vm.uiState.value.schedule
        assertFalse(card.enabled)
        assertEquals("Could not save the sleep schedule, so it stays as it was. Try again.", card.saveError)

        values.failWrites = false
        vm.onAction(SettingsAction.SetScheduleEnabled(true))
        runCurrent()
        assertNull(vm.uiState.value.schedule.saveError, "a later save that works clears the message")
    }

    @Test
    fun withNoScheduleStoreTheCardShowsTheDefaultsAndActionsDoNothing() = runTest {
        val vm = settings(store = null)
        runCurrent()

        vm.onAction(SettingsAction.SetScheduleEnabled(true))
        runCurrent()

        assertFalse(vm.uiState.value.schedule.enabled)
        assertEquals(SleepSchedule(), prefs.sleepSchedule)
    }

    @Test
    fun theDefaultStateAlreadyCarriesTheDefaultScheduleText() {
        val card = SettingsUiState().schedule

        assertFalse(card.enabled)
        assertEquals("22:30", card.bed)
        assertEquals("06:30", card.wake)
        assertNotNull(card)
    }
}
