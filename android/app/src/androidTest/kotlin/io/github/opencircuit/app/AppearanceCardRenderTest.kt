package io.github.opencircuit.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.data.Appearance
import io.github.opencircuit.app.settings.SETTINGS_APPEARANCE_CARD_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_CARD_TAG
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsScreen
import io.github.opencircuit.app.settings.SettingsUiState
import io.github.opencircuit.app.settings.settingsAppearanceTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Appearance card drawn from hand-built states: first on the Settings tab, three choices of
 * which exactly the chosen one reads as selected, every tap read back as the action it sends, in
 * light and in dark. Nothing here writes to the app's preferences.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceCardRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun draw(chosen: Appearance, actions: MutableList<SettingsAction> = mutableListOf(), dark: Boolean = false) {
        compose.setContent { OpenCircuitTheme(dark = dark) { SettingsScreen(SettingsUiState(appearance = chosen), onAction = { actions += it }) } }
    }

    @Test
    fun theCardIsFirstAndOnlyTheChosenOneIsSelectedInLight() = chosenIsSelected(dark = false)

    @Test
    fun theCardIsFirstAndOnlyTheChosenOneIsSelectedInDark() = chosenIsSelected(dark = true)

    private fun chosenIsSelected(dark: Boolean) {
        draw(Appearance.DARK, dark = dark)

        compose.onNodeWithTag(SETTINGS_APPEARANCE_CARD_TAG).assertIsDisplayed()
        val appearance = compose.onNodeWithTag(SETTINGS_APPEARANCE_CARD_TAG).getUnclippedBoundsInRoot()
        val schedule = compose.onNodeWithTag(SETTINGS_SCHEDULE_CARD_TAG).getUnclippedBoundsInRoot()
        assertTrue("appearance ${appearance.top} above schedule ${schedule.top}", appearance.top < schedule.top)
        compose.onNodeWithTag(settingsAppearanceTag(Appearance.DARK)).assertIsSelected()
        for (other in listOf(Appearance.SYSTEM, Appearance.LIGHT)) {
            compose.onNodeWithTag(settingsAppearanceTag(other)).assertIsDisplayed()
            assertFalse(other.name, selected(other))
        }
    }

    private fun selected(choice: Appearance): Boolean {
        val config = compose.onNodeWithTag(settingsAppearanceTag(choice)).fetchSemanticsNode().config
        return SemanticsProperties.Selected in config && config[SemanticsProperties.Selected]
    }

    @Test
    fun eachChoiceSendsItsOwnAction() {
        val actions = mutableListOf<SettingsAction>()
        draw(Appearance.SYSTEM, actions)

        compose.onNodeWithTag(settingsAppearanceTag(Appearance.LIGHT)).performClick()
        compose.onNodeWithTag(settingsAppearanceTag(Appearance.DARK)).performClick()
        compose.onNodeWithTag(settingsAppearanceTag(Appearance.SYSTEM)).performClick()

        assertEquals(
            listOf(
                SettingsAction.SetAppearance(Appearance.LIGHT),
                SettingsAction.SetAppearance(Appearance.DARK),
                SettingsAction.SetAppearance(Appearance.SYSTEM),
            ),
            actions,
        )
    }
}
