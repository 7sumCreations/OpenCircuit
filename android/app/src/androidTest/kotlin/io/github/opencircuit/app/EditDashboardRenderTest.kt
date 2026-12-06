package io.github.opencircuit.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.today.DashboardHidden
import io.github.opencircuit.app.today.DashboardSection
import io.github.opencircuit.app.today.TODAY_GOALS_TAG
import io.github.opencircuit.app.today.TODAY_HIDDEN_HINT_TAG
import io.github.opencircuit.app.today.TODAY_LIST_TAG
import io.github.opencircuit.app.today.TODAY_PLACEHOLDER_TAG
import io.github.opencircuit.app.today.TodayAction
import io.github.opencircuit.app.today.TodayInput
import io.github.opencircuit.app.today.TodayPresenter
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.today.TodayStored
import io.github.opencircuit.app.today.TodayTile
import io.github.opencircuit.app.today.TodayTiles
import io.github.opencircuit.app.today.TodayTrends
import io.github.opencircuit.app.today.TodayUiState
import io.github.opencircuit.app.today.todayOrderRowTag
import io.github.opencircuit.app.today.todayShowTag
import io.github.opencircuit.app.today.todayTileTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.store.DayActivityInputs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * Edit dashboard and the hidden-cards hint drawn from states the presenter built, read back by their
 * semantics: the hero's row says "Always shown" with a switch that cannot be changed; every other
 * row has a Show switch that reads on or off and sends its own action, and Move up / Move down; a
 * hidden section or tile is not drawn; with every tile hidden nothing stands in for them; and the
 * hint at the bottom says how many are hidden and opens Edit dashboard.
 */
@RunWith(AndroidJUnit4::class)
class EditDashboardRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-09-30T18:00:00Z")
    private val today = LocalDate.parse("2026-09-30")

    private fun state(hidden: DashboardHidden = DashboardHidden(), editing: Boolean = false): TodayUiState {
        val stored = TodayStored(trends = TodayTrends(), day = today, activity = DayActivityInputs(today, emptyList(), 6_240, emptyList(), null))
        return TodayPresenter.present(TodayInput(stored, TodaySession(link = LinkState.Authenticated), now, zone)).copy(hidden = hidden, editingOrder = editing)
    }

    private fun draw(s: TodayUiState, actions: MutableList<TodayAction> = mutableListOf(), dark: Boolean = false) {
        compose.setContent { OpenCircuitTheme(dark = dark) { TodayScreen(s, onAction = { actions += it }) } }
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(tag))

    @Test
    fun theHeroRowIsAlwaysShownWithASwitchThatCannotBeChanged() = heroRow(dark = false)

    @Test
    fun theHeroRowIsAlwaysShownInDarkToo() = heroRow(dark = true)

    private fun heroRow(dark: Boolean) {
        draw(state(editing = true), dark = dark)

        scrollTo(todayOrderRowTag("hero"))
        compose.onNodeWithText("Always shown").assertIsDisplayed()
        compose.onNodeWithTag(todayShowTag("hero")).assertIsOn().assertIsNotEnabled()
        compose.onAllNodes(hasContentDescription("Move Hero (heart rate, SpO₂) up")).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription("Move Hero (heart rate, SpO₂) down")).assertCountEquals(0)
    }

    @Test
    fun everySectionAndTileRowHasAShowSwitchAndMoveButtons() {
        draw(state(editing = true))

        for (section in DashboardSection.entries) {
            scrollTo(todayOrderRowTag(section.rawValue))
            compose.onNodeWithTag(todayShowTag(section.rawValue)).assertIsOn().assertIsEnabled()
        }
        for (metric in TodayTile.Metric.entries) {
            val id = metric.name.lowercase(Locale.ROOT)
            scrollTo(todayOrderRowTag(id))
            compose.onNodeWithTag(todayShowTag(id)).assertIsOn().assertIsEnabled()
            val title = TodayTiles.title(metric)
            compose.onNodeWithContentDescription("Move $title up").assertExists()
            compose.onNodeWithContentDescription("Move $title down").assertExists()
        }
    }

    @Test
    fun aSwitchReadsOffForWhatIsHiddenAndSendsItsOwnAction() {
        val actions = mutableListOf<TodayAction>()
        draw(state(hidden = DashboardHidden(sections = setOf(DashboardSection.CALORIES), tiles = setOf(TodayTile.Metric.SKIN_TEMP)), editing = true), actions)

        scrollTo(todayOrderRowTag("calories"))
        compose.onNodeWithTag(todayShowTag("calories")).assertIsOff().performClick()
        scrollTo(todayOrderRowTag("skin_temp"))
        compose.onNodeWithTag(todayShowTag("skin_temp")).assertIsOff().performClick()
        scrollTo(todayOrderRowTag("goals"))
        compose.onNodeWithTag(todayShowTag("goals")).assertIsOn().performClick()
        scrollTo(todayOrderRowTag("sleep"))
        compose.onNodeWithTag(todayShowTag("sleep")).assertIsOn().performClick()

        assertEquals(
            listOf<TodayAction>(
                TodayAction.SetSectionHidden(DashboardSection.CALORIES, hidden = false),
                TodayAction.SetTileHidden(TodayTile.Metric.SKIN_TEMP, hidden = false),
                TodayAction.SetSectionHidden(DashboardSection.GOALS, hidden = true),
                TodayAction.SetTileHidden(TodayTile.Metric.SLEEP, hidden = true),
            ),
            actions,
        )
    }

    @Test
    fun aHiddenTileAndAHiddenSectionAreNotDrawnAndTheHintCountsThem() {
        draw(state(hidden = DashboardHidden(sections = setOf(DashboardSection.GOALS), tiles = setOf(TodayTile.Metric.SKIN_TEMP))))

        scrollTo(todayTileTag(TodayTile.Metric.STEPS))
        compose.onNodeWithTag(todayTileTag(TodayTile.Metric.STEPS)).assertIsDisplayed()
        compose.onAllNodesWithTag(todayTileTag(TodayTile.Metric.SKIN_TEMP)).assertCountEquals(0)
        compose.onAllNodesWithTag(TODAY_GOALS_TAG).assertCountEquals(0)
        scrollTo(TODAY_HIDDEN_HINT_TAG)
        compose.onNodeWithTag(TODAY_HIDDEN_HINT_TAG).assertTextEquals("2 hidden · Edit dashboard")
    }

    @Test
    fun noHintWhenNothingIsHidden() {
        draw(state())
        compose.onAllNodesWithTag(TODAY_HIDDEN_HINT_TAG).assertCountEquals(0)
    }

    @Test
    fun theHintOpensEditDashboard() {
        val actions = mutableListOf<TodayAction>()
        draw(state(hidden = DashboardHidden(tiles = setOf(TodayTile.Metric.HRV))), actions)

        scrollTo(TODAY_HIDDEN_HINT_TAG)
        compose.onNodeWithTag(TODAY_HIDDEN_HINT_TAG).assertTextEquals("1 hidden · Edit dashboard").performClick()

        assertEquals(listOf<TodayAction>(TodayAction.EditOrder(true)), actions)
    }

    @Test
    fun withEveryTileHiddenNothingStandsInForThemAndTheHintSaysEight() {
        draw(state(hidden = DashboardHidden(tiles = TodayTile.Metric.entries.toSet())))

        for (metric in TodayTile.Metric.entries) compose.onAllNodesWithTag(todayTileTag(metric)).assertCountEquals(0)
        compose.onAllNodesWithTag(TODAY_PLACEHOLDER_TAG).assertCountEquals(0)
        scrollTo(TODAY_HIDDEN_HINT_TAG)
        compose.onNodeWithTag(TODAY_HIDDEN_HINT_TAG).assertTextEquals("8 hidden · Edit dashboard")
    }

    @Test
    fun theHintIsNotDrawnWhileEditingBecauseTheSwitchesAreOnScreen() {
        draw(state(hidden = DashboardHidden(tiles = setOf(TodayTile.Metric.HRV)), editing = true))

        compose.onAllNodesWithTag(TODAY_HIDDEN_HINT_TAG).assertCountEquals(0)
        compose.onNodeWithText("Done").assertExists()
    }
}
