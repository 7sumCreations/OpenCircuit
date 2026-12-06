package io.github.opencircuit.app

import android.content.Context
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.data.Appearance
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.data.SharedPreferencesKeyValues
import io.github.opencircuit.app.onboarding.Destination
import io.github.opencircuit.app.settings.AppearanceStore
import io.github.opencircuit.app.settings.SETTINGS_APPEARANCE_CARD_TAG
import io.github.opencircuit.app.settings.settingsAppearanceTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * Appearance Dark, chosen in Settings in the real app, is the theme at once and is still the
 * theme after a restart: the drawn card colour turns dark the moment Dark is tapped; the saved
 * choice is read back by a new preferences object and a new appearance store over the same file,
 * as a cold start builds them; and the recreated activity draws dark again. System is put back
 * afterwards.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceSurvivesRestartOnDeviceTest {

    private val app: OpenCircuitApp
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OpenCircuitApp

    private fun savedPrefs() = PrefsAppPrefs(SharedPreferencesKeyValues(app.getSharedPreferences("opencircuit", Context.MODE_PRIVATE)))

    @get:Rule(order = 0)
    val systemAppearance = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app.container.ringSessions.stopReconnecting() }
            check(app.container.appPrefs.setOnboardingCompleted()) { "could not record that onboarding was done" }
            check(app.container.appearance.set(Appearance.SYSTEM)) { "could not start from System" }
        }

        override fun after() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app.container.ringSessions.stopReconnecting() }
            check(app.container.appearance.set(Appearance.SYSTEM)) { "could not put System back" }
            // Read from the file, not from the live store: what the next launch would find.
            check(savedPrefs().appearance == Appearance.SYSTEM) { "System was not saved again" }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** How light the Appearance card is drawn: its corner pixel, read off the screen. */
    private fun cardLuminance(): Float {
        compose.onNodeWithTag(SETTINGS_APPEARANCE_CARD_TAG).performScrollTo()
        val pixels = compose.onNodeWithTag(SETTINGS_APPEARANCE_CARD_TAG).captureToImage().toPixelMap()
        return pixels[6, 6].luminance()
    }

    @Test
    fun darkChosenInSettingsAppliesAtOnceAndIsStillDarkAfterARestart() {
        compose.openTab(Destination.Settings)
        val before = cardLuminance()

        compose.onNodeWithTag(settingsAppearanceTag(Appearance.DARK)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(settingsAppearanceTag(Appearance.DARK)).assertIsSelected()
        val dark = cardLuminance()
        assertTrue("the card turned dark at once: $before -> $dark", dark < 0.3f && dark < before)

        // A cold start builds a new preferences object and a new store over the same file.
        assertEquals(Appearance.DARK, savedPrefs().appearance)
        assertEquals(Appearance.DARK, AppearanceStore(savedPrefs(), log = {}).appearance.value)

        // The activity is rebuilt and draws dark again, with Dark still the chosen button.
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.openTab(Destination.Settings)
        compose.onNodeWithTag(settingsAppearanceTag(Appearance.DARK)).performScrollTo().assertIsSelected()
        val afterRestart = cardLuminance()
        assertTrue("the card is dark after the restart: $afterRestart", afterRestart < 0.3f)
    }
}
