package io.github.opencircuit.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.health.HEALTH_CONNECT_CARD_TAG
import io.github.opencircuit.app.health.HealthCardAction
import io.github.opencircuit.app.health.HealthCardUi
import io.github.opencircuit.app.settings.SETTINGS_HEALTH_SWITCH_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_BED_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_SWITCH_TAG
import io.github.opencircuit.app.settings.SETTINGS_SCHEDULE_WAKE_TAG
import io.github.opencircuit.app.settings.ScheduleUi
import io.github.opencircuit.app.settings.SettingsPresenter
import io.github.opencircuit.app.settings.SettingsScreen
import io.github.opencircuit.app.settings.SettingsUiState
import io.github.opencircuit.app.sleep.NoticeKind
import io.github.opencircuit.app.sleep.SLEEP_EMPTY_TAG
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.SLEEP_NOTICES_TAG
import io.github.opencircuit.app.sleep.SLEEP_OSA_TAG
import io.github.opencircuit.app.sleep.SLEEP_RECENCY_TAG
import io.github.opencircuit.app.sleep.SleepInput
import io.github.opencircuit.app.sleep.SleepNightInput
import io.github.opencircuit.app.sleep.SleepNoticeInput
import io.github.opencircuit.app.sleep.SleepNoticeResult
import io.github.opencircuit.app.sleep.SleepNotices
import io.github.opencircuit.app.sleep.SleepPresenter
import io.github.opencircuit.app.sleep.SleepSchedule
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepStored
import io.github.opencircuit.app.sleep.SleepTrends
import io.github.opencircuit.app.sleep.SleepTrendsData
import io.github.opencircuit.app.sleep.SleepUiState
import io.github.opencircuit.app.sleep.sleepTrendCardTag
import io.github.opencircuit.app.sleep.sleepTrendChartTag
import io.github.opencircuit.app.today.DashboardHidden
import io.github.opencircuit.app.today.TODAY_HIDDEN_HINT_TAG
import io.github.opencircuit.app.today.TODAY_LIST_TAG
import io.github.opencircuit.app.today.TodayInput
import io.github.opencircuit.app.today.TodayPresenter
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.today.TodayStored
import io.github.opencircuit.app.today.TodayTile
import io.github.opencircuit.app.today.TodayTrends
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.TrendsEngine
import io.github.opencircuit.store.DayActivityInputs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Every Sleep state the screen can be in, and the Settings and Today states that had only one theme
 * drawn, each in light and in dark and read back by text and tags (no screenshots): last night, no
 * night yet, never synced, nights waiting to be saved after a sync, a missed night, a night not
 * synced yet, a night that was cut short, an edited night, the apnea card hidden, one-day trends,
 * the schedule switched on, the Health Connect rows off and on, and the hidden-cards hint.
 * One compose rule hosts one content per test, so each theme is its own test method.
 */
@RunWith(AndroidJUnit4::class)
class StatesInBothThemesRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneOffset.UTC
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
        ),
        isEdited = false,
        measuredInBedSeconds = 25_320.0,
    )

    private val morning = at("2026-12-06T08:30:00Z")

    private fun notices(n: SleepNightInput, now: Instant, lastSync: Instant?, waiting: Int = 0, schedule: SleepSchedule = SleepSchedule()) =
        SleepNotices.compute(SleepNoticeInput(n, null, true, schedule, now, lastSync, waiting, true, utc))

    private fun present(
        n: SleepNightInput?,
        now: Instant = morning,
        lastSync: Instant? = at("2026-12-06T08:00:00Z"),
        result: SleepNoticeResult? = null,
    ): SleepUiState = SleepPresenter.present(SleepInput(SleepStored(n, n?.night), lastSync, true, now, utc, result))

    private fun draw(state: SleepUiState, dark: Boolean) {
        compose.setContent { OpenCircuitTheme(dark = dark) { SleepScreen(state, onAction = {}) } }
    }

    // Last night

    private fun lastNight(dark: Boolean) {
        draw(present(night), dark)
        compose.onNodeWithTag(SLEEP_HEADLINE_TAG).assertIsDisplayed()
        compose.onNodeWithText("22:45 → 05:47", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Good", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_RECENCY_TAG).assertDoesNotExist()
    }

    @Test fun lastNightDrawsInLight() = lastNight(dark = false)

    @Test fun lastNightDrawsInDark() = lastNight(dark = true)

    // No night, never synced

    private fun neverSynced(dark: Boolean) {
        val state = SleepPresenter.present(SleepInput(SleepStored(null, null), null, true, morning, utc))
        draw(state, dark)
        compose.onNodeWithTag(SLEEP_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithText("No sleep yet").assertIsDisplayed()
        compose.onNodeWithText("Connect your ring on the Ring tab", substring = true).assertIsDisplayed()
    }

    @Test fun neverSyncedSaysSoInLight() = neverSynced(dark = false)

    @Test fun neverSyncedSaysSoInDark() = neverSynced(dark = true)

    private fun noNightYet(dark: Boolean) {
        val state = SleepPresenter.present(SleepInput(SleepStored(null, null), at("2026-12-06T08:00:00Z"), true, morning, utc))
        draw(state, dark)
        compose.onNodeWithTag(SLEEP_EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithText("No night stored yet").assertIsDisplayed()
    }

    @Test fun noNightYetSaysWhyInLight() = noNightYet(dark = false)

    @Test fun noNightYetSaysWhyInDark() = noNightYet(dark = true)

    // Nights staged by a sync but not yet saved

    private fun syncing(dark: Boolean) {
        val shown = present(night, result = notices(night, morning, at("2026-12-06T08:00:00Z"), waiting = 2))
        draw(shown, dark)
        compose.onNodeWithTag(SLEEP_RECENCY_TAG).assertIsDisplayed()
        compose.onNodeWithText("2 nights haven't been saved yet", substring = true, useUnmergedTree = true).assertIsDisplayed()
        // The last night stays on screen while the rest is saved.
        compose.onNodeWithTag(SLEEP_HEADLINE_TAG).assertIsDisplayed()
    }

    @Test fun nightsWaitingToBeSavedShowBesideTheLastNightInLight() = syncing(dark = false)

    @Test fun nightsWaitingToBeSavedShowBesideTheLastNightInDark() = syncing(dark = true)

    // Missed night and night not synced yet: the shown night is two days old

    private val oldNight = night.copy(
        night = at("2026-12-04T00:00:00Z"),
        inBedStart = at("2026-12-03T22:45:00Z"), inBedEnd = at("2026-12-04T05:47:00Z"),
        onset = at("2026-12-03T23:04:00Z"), wake = at("2026-12-04T05:39:00Z"),
        hypnogram = emptyList(),
    )

    private fun missed(dark: Boolean) {
        val now = at("2026-12-06T10:00:00Z")
        val result = notices(oldNight, now, lastSync = at("2026-12-06T09:30:00Z"))
        assertEquals(NoticeKind.MISSED, result.recency?.kind)
        draw(present(oldNight, now, at("2026-12-06T09:30:00Z"), result), dark)
        compose.onNodeWithTag(SLEEP_RECENCY_TAG).assertIsDisplayed()
        compose.onNodeWithText("No sleep recorded for last night", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aMissedNightSaysSoInLight() = missed(dark = false)

    @Test fun aMissedNightSaysSoInDark() = missed(dark = true)

    private fun notSyncedYet(dark: Boolean) {
        val now = at("2026-12-06T10:00:00Z")
        val result = notices(oldNight, now, lastSync = at("2026-12-05T20:00:00Z"))
        assertEquals(NoticeKind.NOT_SYNCED, result.recency?.kind)
        draw(present(oldNight, now, at("2026-12-05T20:00:00Z"), result), dark)
        compose.onNodeWithTag(SLEEP_RECENCY_TAG).assertIsDisplayed()
        compose.onNodeWithText("Not synced yet", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aNightNotSyncedYetSaysSoInLight() = notSyncedYet(dark = false)

    @Test fun aNightNotSyncedYetSaysSoInDark() = notSyncedYet(dark = true)

    // A night cut short (the front of it did not transfer)

    private fun truncated(dark: Boolean) {
        val cut = night.copy(
            inBedStart = at("2026-12-06T02:30:00Z"), inBedEnd = at("2026-12-06T06:00:00Z"),
            onset = at("2026-12-06T02:40:00Z"), wake = at("2026-12-06T05:55:00Z"),
            measuredInBedSeconds = 12_600.0, hypnogram = emptyList(),
        )
        val result = notices(cut, morning, at("2026-12-06T08:00:00Z"), schedule = SleepSchedule(enabled = true))
        assertEquals(NoticeKind.CAPTURE, result.rows.first().kind)
        draw(present(cut, result = result), dark)
        compose.onNodeWithTag(SLEEP_NOTICES_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Synced only from 02:30", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aCutShortNightSaysWhereTheCaptureStartedInLight() = truncated(dark = false)

    @Test fun aCutShortNightSaysWhereTheCaptureStartedInDark() = truncated(dark = true)

    // An edited night

    private fun edited(dark: Boolean) {
        val mine = night.copy(isEdited = true, assertedTagged = true, measuredAsleepSeconds = 20_000.0, assertedAsleepSeconds = 24_000.0)
        val result = notices(mine, morning, at("2026-12-06T08:00:00Z"))
        assertEquals(NoticeKind.EDITED, result.rows.single().kind)
        draw(present(mine, result = result), dark)
        compose.onNodeWithText("Edited").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NOTICES_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test fun anEditedNightIsTaggedAndNoticedInLight() = edited(dark = false)

    @Test fun anEditedNightIsTaggedAndNoticedInDark() = edited(dark = true)

    // The apnea card is hidden entirely when the night has no valid window

    private fun osaHidden(dark: Boolean) {
        draw(present(night), dark)
        compose.onNodeWithTag(SLEEP_HEADLINE_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_OSA_TAG).assertDoesNotExist()
        compose.onNodeWithText("Experimental", substring = true).assertDoesNotExist()
    }

    @Test fun noApneaCardWithoutAValidWindowInLight() = osaHidden(dark = false)

    @Test fun noApneaCardWithoutAValidWindowInDark() = osaHidden(dark = true)

    // One-day trends

    private fun oneDayTrends(dark: Boolean) {
        val last = LocalDate.of(2026, 12, 6)
        val data = SleepTrendsData(
            (13 downTo 0).map { back ->
                TrendsEngine.DailyPoint(
                    date = last.minusDays(back.toLong()).atStartOfDay(utc).toInstant(),
                    sleepScore = if (back == 0) 78 else 70, stressScore = 25, sleepMinutes = 420,
                    skinTempC = 36.4, sleepHRAvg = 54.0, sleepHRVAvg = 46.0, sleepSpO2Avg = 0.96, sleepRRAvg = 14.8,
                )
            },
            last,
        )
        draw(SleepUiState(loading = false, trends = SleepTrends.present(data, 1, utc)), dark)
        compose.onNodeWithTag(sleepTrendCardTag(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("78").assertIsDisplayed()
        compose.onNodeWithText("above your usual").assertIsDisplayed()
        compose.onNodeWithTag(sleepTrendChartTag(0)).assertDoesNotExist()
    }

    @Test fun oneDayTrendsDrawTheFigureAndNoChartInLight() = oneDayTrends(dark = false)

    @Test fun oneDayTrendsDrawTheFigureAndNoChartInDark() = oneDayTrends(dark = true)

    // Settings: the schedule switched on, Health Connect off and on

    private fun scheduleOn(dark: Boolean) {
        val ui = ScheduleUi.of(SleepSchedule(enabled = true, bedMinutes = 22 * 60 + 30, wakeMinutes = 6 * 60 + 30), saveError = null)
        compose.setContent { OpenCircuitTheme(dark = dark) { SettingsScreen(SettingsUiState(schedule = ui), onAction = {}) } }
        compose.onNodeWithTag(SETTINGS_SCHEDULE_SWITCH_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_BED_TAG).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag(SETTINGS_SCHEDULE_WAKE_TAG).performScrollTo().assertIsEnabled()
        compose.onNodeWithText("22:30").assertIsDisplayed()
        compose.onNodeWithText("06:30").assertIsDisplayed()
    }

    @Test fun theScheduleSwitchedOnDrawsItsRowsAvailableInLight() = scheduleOn(dark = false)

    @Test fun theScheduleSwitchedOnDrawsItsRowsAvailableInDark() = scheduleOn(dark = true)

    private fun healthOff(dark: Boolean) {
        compose.setContent { OpenCircuitTheme(dark = dark) { SettingsScreen(SettingsUiState(), onAction = {}) } }
        compose.onNodeWithTag(SETTINGS_HEALTH_SWITCH_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(SettingsPresenter.OFF_LINE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(HEALTH_CONNECT_CARD_TAG).assertDoesNotExist()
    }

    @Test fun healthConnectOffDrawsTheSwitchAndItsLineInLight() = healthOff(dark = false)

    @Test fun healthConnectOffDrawsTheSwitchAndItsLineInDark() = healthOff(dark = true)

    private fun healthOn(dark: Boolean) {
        val card = HealthCardUi(headline = "Not connected", button = "Connect Health Connect", action = HealthCardAction.CONNECT, buttonEnabled = true)
        compose.setContent {
            OpenCircuitTheme(dark = dark) {
                SettingsScreen(SettingsUiState(healthOn = true, healthLine = SettingsPresenter.ON_LINE, healthCard = card), onAction = {})
            }
        }
        compose.onNodeWithTag(SETTINGS_HEALTH_SWITCH_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithTag(HEALTH_CONNECT_CARD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Connect Health Connect").performScrollTo().assertIsDisplayed()
    }

    @Test fun healthConnectOnDrawsTheCardInLight() = healthOn(dark = false)

    @Test fun healthConnectOnDrawsTheCardInDark() = healthOn(dark = true)

    // Today: the hidden-cards hint

    private fun hiddenHint(dark: Boolean) {
        val today = LocalDate.parse("2026-09-30")
        val stored = TodayStored(trends = TodayTrends(), day = today, activity = DayActivityInputs(today, emptyList(), 6_240, emptyList(), null))
        val shown = TodayPresenter.present(TodayInput(stored, TodaySession(link = LinkState.Authenticated), Instant.parse("2026-09-30T18:00:00Z"), utc))
            .copy(hidden = DashboardHidden(tiles = setOf(TodayTile.Metric.HRV)))
        compose.setContent { OpenCircuitTheme(dark = dark) { TodayScreen(shown, onAction = {}) } }
        compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(TODAY_HIDDEN_HINT_TAG))
        compose.onNodeWithTag(TODAY_HIDDEN_HINT_TAG).assertTextEquals("1 hidden · Edit dashboard")
    }

    @Test fun theHiddenCardsHintShowsInLight() = hiddenHint(dark = false)

    @Test fun theHiddenCardsHintShowsInDark() = hiddenHint(dark = true)
}
