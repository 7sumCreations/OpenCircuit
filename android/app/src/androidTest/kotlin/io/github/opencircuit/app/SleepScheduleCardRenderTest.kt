package io.github.opencircuit.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.data.SharedPreferencesKeyValues
import io.github.opencircuit.app.settings.SETTINGS_HEALTH_SWITCH_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_BED_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_CARD_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_SWITCH_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_WAKE_TAG
import io.github.opencircuit.app.settings.ScheduleUi
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsScreen
import io.github.opencircuit.app.settings.SettingsUiState
import io.github.opencircuit.app.sleep.SleepSchedule
import io.github.opencircuit.app.ui.OpenCircuitTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Sleep schedule card drawn from hand-built states and read back by its text and semantics: its
 * place between the (empty) Appearance slot and Health Connect, OFF by default with 22:30 and 06:30
 * drawn but the two time rows unavailable, ON with both rows tappable (the time picker answers with
 * the time it opened on), and every tap read back as the action it sends. A last test saves a
 * schedule through the real preferences file and reads it back through a second object over the
 * same file, which is what a relaunch does.
 */
@RunWith(AndroidJUnit4::class)
class SleepScheduleCardRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val file = "sleep-schedule-render-test"

    @Before
    fun clear() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteSharedPreferences(file)
    }

    @After
    fun remove() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteSharedPreferences(file)
    }

    private fun draw(card: ScheduleUi, actions: MutableList<SettingsAction> = mutableListOf(), dark: Boolean = false) {
        compose.setContent { OpenCircuitTheme(dark = dark) { SettingsScreen(SettingsUiState(schedule = card), onAction = { actions += it }) } }
    }

    @Test
    fun theScheduleCardSitsAboveTheHealthConnectSwitch() {
        draw(ScheduleUi())

        val schedule = compose.onNodeWithTag(SETTINGS_SCHEDULE_CARD_TAG).getUnclippedBoundsInRoot()
        val health = compose.onNodeWithTag(SETTINGS_HEALTH_SWITCH_TAG).getUnclippedBoundsInRoot()
        assertTrue("schedule ${schedule.top} above health ${health.top}", schedule.top < health.top)
    }

    @Test
    fun offDrawsTheDefaultTimesAndTheRowsAreUnavailableInLight() = offState(dark = false)

    @Test
    fun offDrawsTheDefaultTimesAndTheRowsAreUnavailableInDark() = offState(dark = true)

    private fun offState(dark: Boolean) {
        draw(ScheduleUi(), dark = dark)

        compose.onNodeWithTag(SETTINGS_SCHEDULE_SWITCH_TAG).assertIsDisplayed().assertIsOff()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_BED_TAG).assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_WAKE_TAG).assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("22:30").assertIsDisplayed()
        compose.onNodeWithText("06:30").assertIsDisplayed()
        compose.onNodeWithText("Off. Turn it on to change these times. The missed-night note still uses them.").assertIsDisplayed()
    }

    @Test
    fun aTapOnAnUnavailableRowSendsNothing() {
        val actions = mutableListOf<SettingsAction>()
        draw(ScheduleUi(), actions)

        compose.onNodeWithTag(SETTINGS_SCHEDULE_BED_TAG).performScrollTo().performClick()

        assertEquals(emptyList<SettingsAction>(), actions)
    }

    @Test
    fun theSwitchSendsItsChoice() {
        val actions = mutableListOf<SettingsAction>()
        draw(ScheduleUi(), actions)

        compose.onNodeWithTag(SETTINGS_SCHEDULE_SWITCH_TAG).performScrollTo().performClick()

        assertEquals(listOf<SettingsAction>(SettingsAction.SetScheduleEnabled(true)), actions)
    }

    @Test
    fun onDrawsTheRowsAvailableAndThePickerAnswersWithTheTimeItOpenedOn() {
        val actions = mutableListOf<SettingsAction>()
        draw(ScheduleUi.of(SleepSchedule(enabled = true, bedMinutes = 22 * 60 + 30, wakeMinutes = 6 * 60 + 30), saveError = null), actions)

        compose.onNodeWithTag(SETTINGS_SCHEDULE_SWITCH_TAG).assertIsOn()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_BED_TAG).assertIsEnabled()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_BED_TAG).performScrollTo().performClick()
        compose.onNodeWithText("OK").assertIsDisplayed().performClick()

        assertEquals(listOf<SettingsAction>(SettingsAction.SetBedTime(22 * 60 + 30)), actions)
    }

    @Test
    fun aRefusedSaveIsShownInWords() {
        draw(ScheduleUi.of(SleepSchedule(), saveError = ScheduleUi.NOT_SAVED))

        compose.onNodeWithText("Could not save the sleep schedule, so it stays as it was. Try again.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aScheduleSavedThroughTheRealFileIsReadBackByANewObjectOverTheSameFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = PrefsAppPrefs(SharedPreferencesKeyValues(context.getSharedPreferences(file, Context.MODE_PRIVATE)))
        assertTrue(first.setSleepSchedule(SleepSchedule(enabled = true, bedMinutes = 23 * 60 + 15, wakeMinutes = 7 * 60 + 5)))

        // A new preferences object over the same file is what the next launch builds.
        val second = PrefsAppPrefs(SharedPreferencesKeyValues(context.getSharedPreferences(file, Context.MODE_PRIVATE)))

        assertEquals(SleepSchedule(enabled = true, bedMinutes = 23 * 60 + 15, wakeMinutes = 7 * 60 + 5), second.sleepSchedule)
    }
}
