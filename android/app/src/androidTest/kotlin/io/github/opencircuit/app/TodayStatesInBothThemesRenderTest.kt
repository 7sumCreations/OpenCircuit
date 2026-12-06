package io.github.opencircuit.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.today.MeasureButtonUi
import io.github.opencircuit.app.today.ReadingUi
import io.github.opencircuit.app.today.TODAY_DETAIL_CHART_TAG
import io.github.opencircuit.app.today.TODAY_DETAIL_TAG
import io.github.opencircuit.app.today.TODAY_GOALS_TAG
import io.github.opencircuit.app.today.TODAY_LIST_TAG
import io.github.opencircuit.app.today.TODAY_MEASURE_HR_TAG
import io.github.opencircuit.app.today.TODAY_MEASURE_SPO2_TAG
import io.github.opencircuit.app.today.TODAY_READINESS_TAG
import io.github.opencircuit.app.today.TODAY_SYNTHESIS_TAG
import io.github.opencircuit.app.today.TileDetailPresenter
import io.github.opencircuit.app.today.TodayInput
import io.github.opencircuit.app.today.TodayNight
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
import io.github.opencircuit.store.SyncLogEntry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The Today states that had only one theme drawn, each in light and in dark and read back by text
 * and tags: the hero with both Measure buttons, the readiness ring with its synthesis line, Goals
 * standing above the tiles, and a tile's trend over a fortnight and over one day. One compose rule
 * hosts one content per test, so each theme is its own test method.
 */
@RunWith(AndroidJUnit4::class)
class TodayStatesInBothThemesRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.parse("2026-09-30")
    private val now = Instant.parse("2026-09-30T10:00:00Z")
    private fun day(o: Int) = today.plusDays(o.toLong()).atStartOfDay(zone).toInstant()

    private fun trends(): TodayTrends {
        val nights = (-5..0).map { o ->
            val wake = day(o).plusSeconds(6 * 3_600L)
            TodayNight(day(o), 420, if (o == 0) 82 else 70, if (o == 0) 34 else 40, 33.5, wake.minusSeconds(8 * 3_600L), wake)
        }
        val hr = (-5..0).flatMap { o -> (8..20).map { h -> QuantitySample(kind = MetricKind.HEART_RATE, start = day(o).plusSeconds(h * 3_600L), value = 60.0 + h) } }
            .filter { it.start <= now }
        return TodayTrends.of(TodayWindowInputs(nights = nights, hr = hr), zone)
    }

    private fun state(): TodayUiState {
        val log = listOf(SyncLogEntry(startedAt = now.minusSeconds(660), finishedAt = now.minusSeconds(600), outcome = "COMPLETE"))
        return TodayPresenter.present(TodayInput(TodayStored(trends = trends()), TodaySession(link = LinkState.Authenticated, log = log), now, zone))
    }

    private fun draw(s: TodayUiState, dark: Boolean) {
        compose.setContent { OpenCircuitTheme(dark = dark) { TodayScreen(s, onAction = {}, animate = false) } }
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(tag))

    private fun measureButtons(dark: Boolean) {
        val hero = TodayUiState(
            loading = false,
            heartRate = ReadingUi("Heart rate", "62", "bpm", "as of 13:02 · 3 h ago"),
            spo2 = ReadingUi("SpO₂", "97", "%", "as of 07:10 · 9 h ago"),
            lastSynced = "Last synced 2 min ago",
            ring = "Connected",
            hrMeasure = MeasureButtonUi(enabled = true),
            spo2Measure = MeasureButtonUi(enabled = true),
        )
        draw(hero, dark)
        compose.onNodeWithTag(TODAY_MEASURE_HR_TAG).assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag(TODAY_MEASURE_SPO2_TAG).assertIsDisplayed().assertIsEnabled()
    }

    @Test fun bothMeasureButtonsDrawInLight() = measureButtons(dark = false)

    @Test fun bothMeasureButtonsDrawInDark() = measureButtons(dark = true)

    private fun readinessAndGoals(dark: Boolean) {
        val s = state()
        draw(s, dark)
        scrollTo(TODAY_READINESS_TAG)
        compose.onNodeWithTag(TODAY_READINESS_TAG).assertIsDisplayed()
        scrollTo(TODAY_SYNTHESIS_TAG)
        compose.onNodeWithText(s.synthesis!!).assertIsDisplayed()
        // Goals and a tile are both reachable; the order itself is pinned by the dashboard order tests.
        scrollTo(TODAY_GOALS_TAG)
        compose.onNodeWithTag(TODAY_GOALS_TAG).assertIsDisplayed()
        scrollTo(todayTileTag(TodayTile.Metric.HEART_RATE))
        compose.onNodeWithTag(todayTileTag(TodayTile.Metric.HEART_RATE)).assertIsDisplayed()
    }

    @Test fun readinessAndGoalsDrawInLight() = readinessAndGoals(dark = false)

    @Test fun readinessAndGoalsDrawInDark() = readinessAndGoals(dark = true)

    private fun tileTrend(dark: Boolean, days: Int) {
        val trends = trends()
        val base = TodayPresenter.present(TodayInput(TodayStored(trends = trends), TodaySession(link = LinkState.Authenticated), now, zone))
        val shown = base.copy(detail = TileDetailPresenter.present(trends, TodayTile.Metric.HEART_RATE, days, today, now, zone))
        draw(shown, dark)
        compose.onNodeWithTag(TODAY_DETAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TODAY_DETAIL_CHART_TAG).assertIsDisplayed()
        compose.onNodeWithText(if (days == 1) "1 day" else "$days days").assertIsDisplayed()
    }

    @Test fun aFortnightTileTrendDrawsInLight() = tileTrend(dark = false, days = 14)

    @Test fun aFortnightTileTrendDrawsInDark() = tileTrend(dark = true, days = 14)

    @Test fun aOneDayTileTrendDrawsInLight() = tileTrend(dark = false, days = 1)

    @Test fun aOneDayTileTrendDrawsInDark() = tileTrend(dark = true, days = 1)
}
