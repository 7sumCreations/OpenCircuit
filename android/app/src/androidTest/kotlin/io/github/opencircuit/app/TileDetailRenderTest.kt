package io.github.opencircuit.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import io.github.opencircuit.app.today.TODAY_LIST_TAG
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.today.TODAY_DETAIL_CHART_TAG
import io.github.opencircuit.app.today.TODAY_DETAIL_NOTE_TAG
import io.github.opencircuit.app.ui.charts.TREND_LEGEND_TAG
import io.github.opencircuit.app.today.TODAY_DETAIL_STATS_TAG
import io.github.opencircuit.app.today.TODAY_DETAIL_TABLE_TAG
import io.github.opencircuit.app.today.TODAY_DETAIL_TAG
import io.github.opencircuit.app.today.TileDetailPresenter
import io.github.opencircuit.app.today.TodayAction
import io.github.opencircuit.app.today.TodayInput
import io.github.opencircuit.app.today.TodayPresenter
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.today.TodayStored
import io.github.opencircuit.app.today.TodayTile
import io.github.opencircuit.app.today.TodayTrends
import io.github.opencircuit.app.today.TodayUiState
import io.github.opencircuit.app.today.TodayWindowInputs
import io.github.opencircuit.app.today.todayTileTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A tile's trend screen drawn from a state the presenter built over synthetic, ring-shaped heart
 * rate, read back by text and semantics: a tile tap asks for its trend; the trend shows the 14 / 30
 * toggle (the open range selected), the chart described in words, MIN / AVG / MAX as one node each,
 * "N of M days", the table of the same rows on request, and back asks to close it.
 */
@RunWith(AndroidJUnit4::class)
class TileDetailRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.parse("2026-10-21")
    private val now = today.atStartOfDay(zone).plusHours(18).toInstant()

    /** Daytime heart rate on 20 of the last 30 days (none 3–12 days back): 60 + (days back % 5). */
    private fun trends(): TodayTrends {
        val hr = (0 until 30).filter { it !in 3..12 }.flatMap { back ->
            val d = today.minusDays(back.toLong())
            (9..17).map { h -> QuantitySample(kind = MetricKind.HEART_RATE, start = d.atStartOfDay(zone).plusHours(h.toLong()).toInstant(), value = 60.0 + back % 5) }
        }
        return TodayTrends.of(TodayWindowInputs(hr = hr), zone)
    }

    private fun state(days: Int?): TodayUiState {
        val base = TodayPresenter.present(TodayInput(TodayStored(trends = trends()), TodaySession(link = LinkState.Authenticated), now, zone))
        return base.copy(detail = days?.let { TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, it, today, now, zone) })
    }

    private fun show(state: TodayUiState): MutableList<TodayAction> {
        val actions = mutableListOf<TodayAction>()
        compose.setContent { OpenCircuitTheme { TodayScreen(state, onAction = { actions += it }) } }
        return actions
    }

    /** The back button says only its label: the arrow drawn in it is not read out as a character too. */
    @Test
    fun theBackButtonSaysOnlyItsLabel() {
        show(state(14))
        compose.onNodeWithContentDescription("Back to Today").assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
    }

    @Test
    fun aTileTapAsksForItsTrend() {
        val actions = show(state(null))
        // Goals now sit above the tiles, so the tile is off screen (not yet composed) until the list is scrolled to it.
        compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(todayTileTag(TodayTile.Metric.HRV)))
        compose.onNodeWithTag(todayTileTag(TodayTile.Metric.HRV)).performScrollTo().performClick()
        assertEquals(listOf<TodayAction>(TodayAction.OpenDetail(TodayTile.Metric.HRV)), actions)
    }

    @Test
    fun fourteenDaysShowTheChartInWordsTheFiguresAndTheTableOnRequest() {
        val s = state(14)
        val detail = s.detail!!
        val actions = show(s)
        compose.onNodeWithTag(TODAY_DETAIL_TAG).assertIsDisplayed()
        compose.onNodeWithText("14 days").assertIsSelected()
        compose.onNodeWithTag(TODAY_DETAIL_CHART_TAG).assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(detail.description)))
        compose.onNodeWithTag(TODAY_DETAIL_STATS_TAG).assertIsDisplayed()
        compose.onNode(hasContentDescription("Lowest 60 beats per minute")).assertIsDisplayed()
        compose.onNode(hasContentDescription("Average 62 beats per minute")).assertIsDisplayed()
        compose.onNode(hasContentDescription("Highest 63 beats per minute")).assertIsDisplayed()
        compose.onNodeWithText("4 of 14 days").assertIsDisplayed()

        compose.onNodeWithText("30 days").performClick()
        compose.onNodeWithText("Show values as a table").performScrollTo().performClick()
        compose.onNodeWithTag(TODAY_DETAIL_TABLE_TAG).assertExists()
        compose.onNodeWithText("Fri 16 Oct").assertExists()
        compose.onNodeWithContentDescription("Back to Today").performClick()
        assertEquals(listOf(TodayAction.DetailRange(30), TodayAction.CloseDetail), actions)
    }

    @Test
    fun closingATrendReturnsToTodayWhereTheUserLeftIt() {
        val today = state(null)
        var shown by mutableStateOf(today)
        compose.setContent { OpenCircuitTheme { TodayScreen(shown, onAction = { }) } }
        val steps = todayTileTag(TodayTile.Metric.STEPS)
        compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(steps))
        compose.onNodeWithTag(steps).assertIsDisplayed()

        shown = state(14)
        compose.onNodeWithTag(TODAY_DETAIL_TAG).assertIsDisplayed()
        // Covered, and out of a screen reader's reach while it is.
        compose.onNodeWithTag(steps).assertDoesNotExist()
        shown = today
        compose.onNodeWithTag(TODAY_DETAIL_TAG).assertDoesNotExist()
        // Not scrolled back to the top: the list kept its place under the trend.
        compose.onNodeWithTag(steps).assertIsDisplayed()
    }

    /** A detail for [metric] over [inputs], built the way the screen does: the shown day's own readings kept for 1 day. */
    private fun stateFor(metric: TodayTile.Metric, days: Int, inputs: TodayWindowInputs): TodayUiState {
        val trends = TodayTrends.of(inputs, zone, today)
        val base = TodayPresenter.present(TodayInput(TodayStored(trends = trends), TodaySession(link = LinkState.Authenticated), now, zone))
        return base.copy(detail = TileDetailPresenter.present(trends, metric, days, today, now, zone))
    }

    private fun fiveMinuteHeartRate(): List<QuantitySample> =
        (0 until 288).map { QuantitySample(kind = MetricKind.HEART_RATE, start = today.atStartOfDay(zone).toInstant().plusSeconds(it * 300L), value = 60.0 + it % 7) }

    @Test
    fun oneDayDrawsTheDaysHeartRateWithItsReadingCountAndNoDailyLegend() {
        val s = stateFor(TodayTile.Metric.HEART_RATE, 1, TodayWindowInputs(hr = fiveMinuteHeartRate()))
        show(s)
        compose.onNodeWithText("1 day").assertIsSelected()
        compose.onNodeWithText("Heart rate (bpm), through the day").assertIsDisplayed()
        compose.onNodeWithTag(TODAY_DETAIL_CHART_TAG).assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s.detail!!.description)))
        compose.onNodeWithText("288 readings").assertIsDisplayed()
        compose.onNodeWithTag(TREND_LEGEND_TAG).assertDoesNotExist()
    }

    @Test
    fun theDailyRangesExplainTheDashedBridgeAndTheTwoDotsInWords() {
        show(state(14))
        compose.onNodeWithTag(TREND_LEGEND_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Dashed line: no reading between two days that have one").assertIsDisplayed()
        compose.onNodeWithText("Outlined dot: a day with a reading").assertIsDisplayed()
        compose.onNodeWithText("Filled dot: the latest day").assertIsDisplayed()
    }

    private fun stepsSentenceShowsOn(days: Int) {
        val start = today.atStartOfDay(zone).toInstant().plusSeconds(8 * 3_600L)
        val steps = listOf(io.github.opencircuit.store.StepSample(start, start.plusSeconds(600), 400, false))
        show(stateFor(TodayTile.Metric.STEPS, days, TodayWindowInputs(stepDeltas = steps)))
        compose.onNodeWithTag(TODAY_DETAIL_NOTE_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Counts steps only while the ring is connected to this phone.").assertIsDisplayed()
    }

    @Test
    fun theStepsSentenceShowsOnOneDay() = stepsSentenceShowsOn(1)

    @Test
    fun theStepsSentenceShowsOnFourteenDays() = stepsSentenceShowsOn(14)

    @Test
    fun theStepsSentenceShowsOnThirtyDays() = stepsSentenceShowsOn(30)

    @Test
    fun thirtyDaysCountTheWiderWindow() {
        show(state(30))
        compose.onNodeWithText("30 days").assertIsSelected()
        compose.onNodeWithText("20 of 30 days").assertIsDisplayed()
        compose.onNodeWithText("Heart rate (bpm), last 30 days").assertIsDisplayed()
    }
}
