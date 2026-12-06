package io.github.opencircuit.app

import io.github.opencircuit.app.data.Appearance
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.health.HealthAccessState
import io.github.opencircuit.app.health.HealthCardSources
import io.github.opencircuit.app.health.HealthFlushState
import io.github.opencircuit.app.health.HealthSwitch
import io.github.opencircuit.app.settings.AppearanceStore
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Appearance: System (the default), Light or Dark, saved as a word under `appearance.v1`. A change
 * shows at once, survives a relaunch (a second prefs instance over the same storage), a value this
 * build does not know or a value of the wrong type reads as System, a refused save leaves the choice
 * as it was, and a change is a preference, not data: it leaves no line in the diagnostics.
 */
class AppearancePrefsTest {

    private val values = InMemoryKeyValues()
    private val prefs = PrefsAppPrefs(values)

    @Test
    fun theDefaultIsSystem() {
        assertEquals(Appearance.SYSTEM, prefs.appearance)
    }

    @Test
    fun aChoiceIsSavedAsAWordAndSurvivesARelaunch() {
        assertTrue(prefs.setAppearance(Appearance.DARK))
        assertEquals("dark", values.raw("appearance.v1"))
        assertEquals(Appearance.DARK, PrefsAppPrefs(values).appearance)

        assertTrue(prefs.setAppearance(Appearance.LIGHT))
        assertEquals("light", values.raw("appearance.v1"))
        assertEquals(Appearance.LIGHT, PrefsAppPrefs(values).appearance)

        assertTrue(prefs.setAppearance(Appearance.SYSTEM))
        assertEquals("system", values.raw("appearance.v1"))
        assertEquals(Appearance.SYSTEM, PrefsAppPrefs(values).appearance)
    }

    @Test
    fun anUnknownOrDamagedValueReadsAsSystem() {
        for (damaged in listOf("sepia", "", "DARK", " dark", "dark,light")) {
            values.putRaw("appearance.v1", damaged)
            assertEquals(Appearance.SYSTEM, prefs.appearance, "\"$damaged\"")
        }
        for (wrongType in listOf(true, 2, 1.5f)) {
            values.putRaw("appearance.v1", wrongType)
            assertEquals(Appearance.SYSTEM, prefs.appearance, wrongType.toString())
        }
    }

    @Test
    fun aRefusedSaveReportsFalseAndKeepsTheOldChoice() {
        prefs.setAppearance(Appearance.LIGHT)
        values.failWrites = true

        assertFalse(prefs.setAppearance(Appearance.DARK))

        assertEquals(Appearance.LIGHT, prefs.appearance)
    }

    @Test
    fun systemFollowsThePhoneWhileLightAndDarkDoNot() {
        assertTrue(Appearance.SYSTEM.isDark(systemDark = true))
        assertFalse(Appearance.SYSTEM.isDark(systemDark = false))
        assertFalse(Appearance.LIGHT.isDark(systemDark = true))
        assertFalse(Appearance.LIGHT.isDark(systemDark = false))
        assertTrue(Appearance.DARK.isDark(systemDark = true))
        assertTrue(Appearance.DARK.isDark(systemDark = false))
    }

    @Test
    fun theStoreStartsFromTheSavedChoiceAndShowsAChangeAtOnce() {
        prefs.setAppearance(Appearance.DARK)
        val store = AppearanceStore(PrefsAppPrefs(values), log = {})
        assertEquals(Appearance.DARK, store.appearance.value)

        assertTrue(store.set(Appearance.LIGHT))

        assertEquals(Appearance.LIGHT, store.appearance.value)
        assertEquals(Appearance.LIGHT, AppearanceStore(PrefsAppPrefs(values), log = {}).appearance.value, "a new store over the same storage reads it")
    }

    @Test
    fun aChangeThatCouldNotBeSavedIsNotShown() {
        val logged = mutableListOf<String>()
        val store = AppearanceStore(prefs, log = { logged += it })
        values.failWrites = true

        assertFalse(store.set(Appearance.DARK))

        assertEquals(Appearance.SYSTEM, store.appearance.value)
        assertEquals(1, logged.size)
    }

    @Test
    fun aSavedChangeLeavesNoDiagnosticsLine() {
        val logged = mutableListOf<String>()
        val store = AppearanceStore(prefs, log = { logged += it })

        store.set(Appearance.DARK)
        store.set(Appearance.LIGHT)
        store.set(Appearance.SYSTEM)

        assertEquals(emptyList(), logged, "appearance is a preference: nothing is written about it")
    }

    @Test
    fun theSettingsStateShowsTheChoiceAndTheActionSavesIt() = runTest {
        val vm = settings(AppearanceStore(prefs, log = {}))
        runCurrent()
        assertEquals(Appearance.SYSTEM, vm.uiState.value.appearance)

        vm.onAction(SettingsAction.SetAppearance(Appearance.DARK))
        runCurrent()

        assertEquals(Appearance.DARK, vm.uiState.value.appearance)
        assertEquals(Appearance.DARK, PrefsAppPrefs(values).appearance)
    }

    private fun TestScope.settings(store: AppearanceStore?) = SettingsViewModel(
        switch = HealthSwitch(prefs, log = {}),
        health = HealthCardSources(MutableStateFlow(HealthAccessState()), MutableStateFlow(HealthFlushState()), writeNow = {}),
        scope = backgroundScope,
        wallClock = { Instant.parse("2026-12-06T10:00:00Z") },
        clockTicks = flowOf(Unit),
        appearance = store,
    )
}
