package io.github.opencircuit.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.SLEEP_TRENDS_TAG
import io.github.opencircuit.app.sleep.SleepAction
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepTrends
import io.github.opencircuit.app.sleep.SleepTrendsData
import io.github.opencircuit.app.sleep.SleepUiState
import io.github.opencircuit.app.sleep.sleepTrendCardTag
import io.github.opencircuit.app.sleep.sleepTrendChartTag
import io.github.opencircuit.app.sleep.sleepTrendRangeTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.TrendsEngine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The sleep trend section drawn from hand-built states and read back by its text and semantics, in
 * light and in dark: the eight cards in order, the three range buttons (each tap read back as the
 * action it sends), a fortnight card with its chart and description, a one-day card with its figure
 * and its place against usual and no chart, and the skin temperature card absent without one.
 */
@RunWith(AndroidJUnit4::class)
class SleepTrendsRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneOffset.UTC
    private val last = LocalDate.of(2026, 12, 6)

    private fun data(skin: Boolean): SleepTrendsData = SleepTrendsData(
        (13 downTo 0).map { back ->
            TrendsEngine.DailyPoint(
                date = last.minusDays(back.toLong()).atStartOfDay(utc).toInstant(),
                sleepScore = if (back == 0) 78 else 70, stressScore = 25, sleepMinutes = if (back == 0) 373 else 420,
                skinTempC = if (skin) 36.4 else null, sleepHRAvg = 54.0, sleepHRVAvg = 46.0, sleepSpO2Avg = 0.96, sleepRRAvg = 14.8,
            )
        },
        last,
    )

    private fun draw(days: Int, skin: Boolean = true, dark: Boolean = false, actions: MutableList<SleepAction> = mutableListOf()) {
        val ui = SleepUiState(loading = false, trends = SleepTrends.present(data(skin), days, utc))
        compose.setContent { OpenCircuitTheme(dark = dark) { SleepScreen(ui, onAction = { actions += it }) } }
    }

    private val titles = listOf(
        "Sleep score", "Overnight stress", "Sleep duration", "Skin temperature", "Sleep heart rate", "Sleep HRV", "Sleep SpO₂", "Breathing rate",
    )

    @Test
    fun theEightCardsAreDrawnInOrderWithAChartAndItsDescriptionOverAFortnightInLight() = eightCards(dark = false)

    @Test
    fun theEightCardsAreDrawnInOrderWithAChartAndItsDescriptionOverAFortnightInDark() = eightCards(dark = true)

    private fun eightCards(dark: Boolean) {
        draw(14, dark = dark)
        compose.onNodeWithTag(SLEEP_TRENDS_TAG).performScrollTo().assertIsDisplayed()
        titles.forEachIndexed { i, title ->
            compose.onNodeWithTag(sleepTrendCardTag(i)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag(sleepTrendChartTag(i)).performScrollTo().assertIsDisplayed()
            compose.onNode(hasTestTag(sleepTrendChartTag(i)) and hasContentDescription("$title over the last 14 days", substring = true)).assertIsDisplayed()
        }
    }

    @Test
    fun withNoSkinTemperatureTheSkinCardIsNotThere() {
        draw(14, skin = false)

        compose.onNodeWithTag(sleepTrendCardTag(6)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(sleepTrendCardTag(7)).assertDoesNotExist()
        compose.onNodeWithText("Skin temperature").assertDoesNotExist()
    }

    @Test
    fun oneDayDrawsTheFigureAndItsPlaceAgainstUsualAndNoChart() {
        draw(1)

        compose.onNodeWithTag(sleepTrendCardTag(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("78").assertIsDisplayed()
        compose.onNodeWithText("above your usual").assertIsDisplayed()
        titles.indices.forEach { compose.onNodeWithTag(sleepTrendChartTag(it)).assertDoesNotExist() }
    }

    @Test
    fun theRangeButtonsSendTheirRange() {
        val actions = mutableListOf<SleepAction>()
        draw(14, actions = actions)

        for (days in listOf(1, 30, 14)) {
            compose.onNodeWithTag(sleepTrendRangeTag(days)).performScrollTo().performClick()
        }

        assertEquals(listOf(SleepAction.SetTrendRange(1), SleepAction.SetTrendRange(30), SleepAction.SetTrendRange(14)), actions)
    }
}
