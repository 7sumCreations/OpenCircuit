package io.github.opencircuit.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.SLEEP_EMPTY_TAG
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.SLEEP_HYPNOGRAM_TAG
import io.github.opencircuit.app.sleep.SLEEP_LOADING_TAG
import io.github.opencircuit.app.sleep.SLEEP_NO_TIMELINE
import io.github.opencircuit.app.sleep.SLEEP_READOUT_HINT
import io.github.opencircuit.app.sleep.SLEEP_READOUT_TAG
import io.github.opencircuit.app.sleep.SLEEP_STAGE_LIST_TAG
import io.github.opencircuit.app.sleep.SLEEP_STAGE_TOGGLE_TAG
import io.github.opencircuit.app.sleep.SLEEP_WINDOW_TAG
import io.github.opencircuit.app.sleep.SleepAction
import io.github.opencircuit.app.sleep.SleepInput
import io.github.opencircuit.app.sleep.SleepNightInput
import io.github.opencircuit.app.sleep.SleepPresenter
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepStored
import io.github.opencircuit.app.sleep.SleepUiState
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The Sleep screen drawn from hand-built states and read back by its text: the headline (asleep,
 * in bed, the in-bed range, the score and its tier word), a tap on the hypnogram reading one block
 * out and a second tap clearing it, the stage list for a screen reader, a night with no stored
 * timeline, and the empty states with their words.
 */
@RunWith(AndroidJUnit4::class)
class SleepScreenRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun at(text: String): Instant = Instant.parse(text)

    private val night = SleepNightInput(
        night = at("2026-12-06T00:00:00Z"),
        inBedStart = at("2026-12-05T22:45:00Z"), inBedEnd = at("2026-12-06T05:47:00Z"),
        onset = at("2026-12-05T23:04:00Z"), wake = at("2026-12-06T05:39:00Z"),
        asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 0,
        hypnogram = listOf(
            SleepSegment(at("2026-12-05T22:45:00Z"), at("2026-12-05T23:04:00Z"), SleepStage.AWAKE),
            SleepSegment(at("2026-12-05T23:04:00Z"), at("2026-12-06T01:00:00Z"), SleepStage.ASLEEP_CORE),
            SleepSegment(at("2026-12-06T01:00:00Z"), at("2026-12-06T01:45:00Z"), SleepStage.ASLEEP_DEEP),
        ),
        isEdited = false,
    )

    private fun state(n: SleepNightInput? = night, stored: SleepStored? = SleepStored(n, n?.night)): SleepUiState =
        SleepPresenter.present(SleepInput(stored, at("2026-12-06T08:30:00Z"), true, at("2026-12-06T09:00:00Z"), ZoneOffset.UTC))

    @Test
    fun theHeadlineShowsAsleepInBedTheInBedRangeAndTheScoreWithItsTierWord() {
        compose.setContent { SleepScreen(state(), onAction = {}) }
        // The headline is one merged node for a screen reader; its parts are read from the unmerged tree.
        compose.onNodeWithTag(SLEEP_HEADLINE_TAG).assertIsDisplayed()
        compose.onNodeWithText("6 h 13 m", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("7 h 02 m in bed", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_WINDOW_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("22:45 → 05:47", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("78", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Good", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Sat, Dec 5 → Sun, Dec 6", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Last night", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun tappingTheHypnogramReadsABlockOutAndTappingItAgainClearsIt() {
        compose.setContent { SleepScreen(state(), onAction = {}) }
        compose.onNodeWithText(SLEEP_READOUT_HINT).assertIsDisplayed()
        // The middle of the chart is inside the Light block (23:04 – 01:00) on any phone width.
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performTouchInput { click(Offset(width * 0.55f, height / 2f)) }
        compose.onNodeWithTag(SLEEP_READOUT_TAG).assertIsDisplayed()
        compose.onNodeWithText("Light · 23:04 – 01:00 · 1h 56m").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performTouchInput { click(Offset(width * 0.55f, height / 2f)) }
        compose.onNodeWithText(SLEEP_READOUT_HINT).assertIsDisplayed()
    }

    @Test
    fun theStageListHasOneRowPerBlockAndOpensFromItsToggle() {
        compose.setContent { SleepScreen(state(), onAction = {}) }
        compose.onNodeWithText("Show the stage list (3)").performClick()
        compose.onNodeWithTag(SLEEP_STAGE_LIST_TAG).assertIsDisplayed()
        compose.onNodeWithText("Awake · 22:45 – 23:04 · 19m").assertIsDisplayed()
        compose.onNodeWithText("Light · 23:04 – 01:00 · 1h 56m").assertIsDisplayed()
        compose.onNodeWithText("Deep · 01:00 – 01:45 · 45m").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_STAGE_TOGGLE_TAG).performClick()
        compose.onNodeWithTag(SLEEP_STAGE_LIST_TAG).assertDoesNotExist()
    }

    @Test
    fun aNightWithNoStoredTimelineSaysSoAndDrawsNoChart() {
        compose.setContent { SleepScreen(state(night.copy(hypnogram = emptyList())), onAction = {}) }
        compose.onNodeWithText(SLEEP_NO_TIMELINE).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).assertDoesNotExist()
        compose.onNodeWithText("6 h 13 m", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun anEditedNightIsTaggedEdited() {
        compose.setContent { SleepScreen(state(night.copy(isEdited = true)), onAction = {}) }
        compose.onNodeWithText("Edited").assertIsDisplayed()
    }

    @Test
    fun beforeTheFirstLoadASameSizePlaceholderShowsAndNoEmptyStateIsClaimed() {
        compose.setContent { SleepScreen(SleepUiState(), onAction = {}) }
        compose.onNodeWithTag(SLEEP_LOADING_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_EMPTY_TAG).assertDoesNotExist()
    }

    @Test
    fun noNightStoredSaysWhyInWords() {
        compose.setContent { SleepScreen(state(null, SleepStored(null, null)), onAction = {}) }
        compose.onNodeWithTag(SLEEP_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithText("No night stored yet").assertIsDisplayed()
    }

    @Test
    fun aPickedDayWithNoNightOffersTheLatestNight() {
        val actions = mutableListOf<SleepAction>()
        val stored = SleepStored(null, at("2026-12-06T00:00:00Z"), LocalDate.parse("2026-12-03"))
        compose.setContent { SleepScreen(state(null, stored), onAction = { actions += it }) }
        compose.onNodeWithText("No sleep stored for Thu, Dec 3").assertIsDisplayed()
        compose.onNodeWithText("Show the latest night").performClick()
        assertEquals(listOf<SleepAction>(SleepAction.ShowLatest), actions)
    }
}
