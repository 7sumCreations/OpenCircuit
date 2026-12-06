package io.github.opencircuit.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.NapInput
import io.github.opencircuit.app.sleep.SLEEP_EDIT_TAG
import io.github.opencircuit.app.sleep.SLEEP_HYPNOGRAM_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_ADD_TAG
import io.github.opencircuit.app.sleep.SLEEP_NEXT_TAG
import io.github.opencircuit.app.sleep.SLEEP_PICK_TAG
import io.github.opencircuit.app.sleep.SLEEP_PREVIOUS_TAG
import io.github.opencircuit.app.sleep.SLEEP_STAGE_TOGGLE_TAG
import io.github.opencircuit.app.sleep.SleepDetail
import io.github.opencircuit.app.sleep.SleepInput
import io.github.opencircuit.app.sleep.SleepNightInput
import io.github.opencircuit.app.sleep.SleepPresenter
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepStored
import io.github.opencircuit.app.sleep.SleepStripData
import io.github.opencircuit.app.sleep.SleepTrends
import io.github.opencircuit.app.sleep.SleepTrendsData
import io.github.opencircuit.app.sleep.SleepUiState
import io.github.opencircuit.app.sleep.StripNight
import io.github.opencircuit.app.sleep.sleepDayTag
import io.github.opencircuit.app.sleep.sleepNapRowTag
import io.github.opencircuit.app.sleep.sleepRatingTag
import io.github.opencircuit.app.sleep.sleepTrendChartTag
import io.github.opencircuit.app.sleep.sleepTrendRangeTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.TrendsEngine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * What a screen reader and a finger need from the Sleep tab: the screen's title and the night's
 * title are headings, every control on the night page (the browser's arrows and cells, Pick a night,
 * Edit night, the stage list toggle, a nap row and Add a nap, the nine rating dots, the three trend
 * ranges) is at least 48 dp each way, and the charts (the hypnogram, the stage bar, each trend
 * chart) carry a description in words. The tier word, the stage list, the rating dots and the live
 * heart are covered where they are drawn.
 */
@RunWith(AndroidJUnit4::class)
class SleepAccessibilityTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneOffset.UTC
    private fun at(text: String): Instant = Instant.parse(text)

    private val night = SleepNightInput(
        night = at("2026-12-06T00:00:00Z"),
        inBedStart = at("2026-12-05T22:45:00Z"), inBedEnd = at("2026-12-06T05:47:00Z"),
        onset = at("2026-12-05T23:04:00Z"), wake = at("2026-12-06T05:39:00Z"),
        asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 7,
        hypnogram = listOf(
            SleepSegment(at("2026-12-05T22:45:00Z"), at("2026-12-05T23:04:00Z"), SleepStage.AWAKE),
            SleepSegment(at("2026-12-05T23:04:00Z"), at("2026-12-06T01:00:00Z"), SleepStage.ASLEEP_CORE),
            SleepSegment(at("2026-12-06T01:00:00Z"), at("2026-12-06T01:45:00Z"), SleepStage.ASLEEP_DEEP),
        ),
        isEdited = false,
    )

    private val last = LocalDate.of(2026, 12, 6)

    private fun trends(): SleepTrendsData = SleepTrendsData(
        (13 downTo 0).map { back ->
            TrendsEngine.DailyPoint(
                date = last.minusDays(back.toLong()).atStartOfDay(zone).toInstant(),
                sleepScore = 70, stressScore = 25, sleepMinutes = 420,
                skinTempC = 36.4, sleepHRAvg = 54.0, sleepHRVAvg = 46.0, sleepSpO2Avg = 0.96, sleepRRAvg = 14.8,
            )
        },
        last,
    )

    /** The night page with everything it can draw: the browser, a nap, the rating and the trends. */
    private fun full(): SleepUiState {
        val detail = SleepDetail(
            naps = listOf(NapInput(at("2026-12-06T10:15:00Z"), at("2026-12-06T10:50:00Z"), 35, manuallyAdded = true, edited = false)),
            strip = SleepStripData(
                nights = listOf(StripNight(at("2026-12-04T00:00:00Z"), 400), StripNight(night.night, 373)),
                from = last.minusDays(6), to = last,
                previous = at("2026-12-04T00:00:00Z"), next = null, hasEarlier = false,
            ),
        )
        val stored = SleepStored(night, night.night, detail = detail)
        val shown = SleepPresenter.present(SleepInput(stored, at("2026-12-06T08:30:00Z"), true, at("2026-12-06T09:00:00Z"), zone))
        return shown.copy(trends = SleepTrends.present(trends(), 14, zone))
    }

    private fun draw(state: SleepUiState) {
        compose.setContent { OpenCircuitTheme { SleepScreen(state, onAction = {}) } }
    }

    private fun heading(title: String) = compose.onNode(isHeading() and hasText(title, substring = false)).assertIsDisplayed()

    @Test
    fun theScreenTitleAndTheNightTitleAreHeadings() {
        draw(full())
        heading("Sleep")
        heading("Sat, Dec 5 → Sun, Dec 6")
    }

    @Test
    fun theEmptyNightsTitleIsAHeading() {
        draw(SleepPresenter.present(SleepInput(SleepStored(null, null), null, true, at("2026-12-06T09:00:00Z"), zone)))
        heading("No sleep yet")
    }

    @Test
    fun everyControlOnTheNightPageIsAtLeast48dp() {
        draw(full())
        // The touch area is what the accessibility services are told: a 40 dp button is grown to the minimum target.
        val min = with(compose.density) { 48.dp.toPx() } - 0.5f
        val small = mutableListOf<String>()
        fun measure(tag: String) {
            val touch = compose.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            if (touch.width < min || touch.height < min) small += "$tag: touch area $touch"
        }
        // Pick a night sits in the top bar, outside the scrolling page.
        compose.onNodeWithTag(SLEEP_PICK_TAG).assertIsDisplayed()
        measure(SLEEP_PICK_TAG)
        val tags = listOf(
            SLEEP_PREVIOUS_TAG, SLEEP_NEXT_TAG, SLEEP_EDIT_TAG, SLEEP_STAGE_TOGGLE_TAG,
            sleepDayTag(last), sleepDayTag(last.minusDays(1)), sleepNapRowTag(0), SLEEP_NAP_ADD_TAG,
        ) + (1..9).map(::sleepRatingTag) + listOf(1, 14, 30).map(::sleepTrendRangeTag)
        for (tag in tags) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            measure(tag)
        }
        assertEquals(emptyList<String>(), small)
    }

    @Test
    fun theHypnogramTheStageBarAndEveryTrendChartDescribeThemselvesInWords() {
        draw(full())
        compose.onNode(hasTestTag(SLEEP_HYPNOGRAM_TAG) and hasContentDescription("Hypnogram, 22:45 to 05:47: 3 blocks", substring = true)).assertIsDisplayed()
        compose.onNode(hasContentDescription("Time in each stage:", substring = true)).performScrollTo().assertIsDisplayed()
        for (i in 0 until 8) {
            compose.onNode(hasTestTag(sleepTrendChartTag(i)) and hasContentDescription("over the last 14 days", substring = true)).performScrollTo().assertIsDisplayed()
        }
    }
}
