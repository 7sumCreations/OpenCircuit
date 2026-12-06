package io.github.opencircuit.app

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.data.SharedPreferencesKeyValues
import io.github.opencircuit.app.sleep.SleepRepository
import io.github.opencircuit.app.sleep.SleepScheduleStore
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepViewModel
import io.github.opencircuit.app.sleep.sleepTrendCardTag
import io.github.opencircuit.app.sleep.sleepTrendChartTag
import io.github.opencircuit.app.sleep.sleepTrendRangeTag
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The sleep schedule and the trend cards on a device, over a real store seeded through the store's
 * public API and the real preferences file: a night that began long after the scheduled bedtime
 * gets the capture hint on screen only once the schedule is turned on (and keeps it through a new
 * schedule object over the same file, as after a relaunch); the eight trend cards are drawn from
 * the store's own nights with all three ranges. Everything it saves is deleted afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SleepScheduleAndTrendsOnDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneOffset.UTC
    private val now: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = "sleep-schedule-device-test"
    private lateinit var db: StoreDatabase

    private fun prefs() = PrefsAppPrefs(
        SharedPreferencesKeyValues(InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences(file, Context.MODE_PRIVATE)),
    )

    @Before
    fun clearFile() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteSharedPreferences(file)
    }

    @After
    fun tearDown() {
        scope.cancel()
        if (::db.isInitialized) runBlocking { db.close() }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteSharedPreferences(file)
    }

    /** A night keyed on [day], in bed from [bed] to [wake]. */
    private suspend fun save(day: String, bed: Instant, wake: Instant, score: Int, skin: Double = 0.0) {
        val dayStart = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(600), wake.minusSeconds(300), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(600), wake.minusSeconds(300),
            SleepNightExtras(sleepScore = score, skinTempC = skin, hypnogram = timeline), now, utc,
        )
    }

    private fun viewModel(store: SleepScheduleStore) = SleepViewModel(
        source = SleepRepository({ db }),
        session = MutableStateFlow(TodaySession(logLoaded = true)),
        scope = scope,
        wallClock = { now },
        zone = { utc },
        clockTicks = flow { emit(Unit); awaitCancellation() },
        saved = SavedStateHandle(),
        schedule = store.schedule,
    )

    private fun show(vm: SleepViewModel) {
        compose.setContent {
            val state = vm.uiState.collectAsState()
            OpenCircuitTheme(dark = false) { SleepScreen(state.value, vm::onAction) }
        }
    }

    private fun ComposeContentTestRule.count(tag: String): Int = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun ComposeContentTestRule.countText(text: String, substring: Boolean = false): Int =
        onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().size

    @Test
    fun aLateStartedNightGetsTheCaptureHintOnlyOnceTheScheduleIsOnAndKeepsItAfterARelaunch() {
        db = runBlocking { StoreFactory.openInMemory() }
        runBlocking { save("2026-12-06", Instant.parse("2026-12-06T01:45:00Z"), Instant.parse("2026-12-06T05:15:00Z"), score = 60) }
        val store = SleepScheduleStore(prefs(), log = {})
        show(viewModel(store))
        compose.waitUntil(15_000) { compose.countText("Sleep trends") > 0 }
        compose.onNodeWithText("Synced only from", substring = true).assertDoesNotExist()

        store.setEnabled(true)

        compose.waitUntil(15_000) { compose.countText("Synced only from 01:45", substring = true) > 0 }
        compose.onNodeWithText("Synced only from 01:45", substring = true).performScrollTo().assertIsDisplayed()

        // A new schedule object over the same file is what the next launch builds: the saved ON is already there.
        assertTrue(SleepScheduleStore(prefs(), log = {}).schedule.value.enabled)
    }

    @Test
    fun theEightTrendCardsAreDrawnFromTheStoresNightsWithAllThreeRanges() {
        db = runBlocking { StoreFactory.openInMemory() }
        runBlocking {
            for (back in 13 downTo 0) {
                val day = LocalDate.parse("2026-12-06").minusDays(back.toLong())
                val dayStart = day.atStartOfDay(utc).toInstant()
                save(day.toString(), dayStart.minusSeconds(4_000), dayStart.plusSeconds(22_000), score = 70 + back % 3, skin = if (back == 2) 36.2 else 0.0)
            }
        }
        show(viewModel(SleepScheduleStore(prefs(), log = {})))
        compose.waitUntil(15_000) { compose.count(sleepTrendCardTag(7)) > 0 }

        // A fortnight: eight cards, each with its chart.
        for (i in 0..7) {
            compose.onNodeWithTag(sleepTrendCardTag(i)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag(sleepTrendChartTag(i)).assertIsDisplayed()
        }

        // One day: no chart on any card.
        compose.onNodeWithTag(sleepTrendRangeTag(1)).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.count(sleepTrendChartTag(0)) == 0 }
        assertEquals(0, (0..7).sumOf { compose.count(sleepTrendChartTag(it)) })
        compose.onNodeWithTag(sleepTrendCardTag(7)).performScrollTo().assertIsDisplayed()

        // A month: the charts are back.
        compose.onNodeWithTag(sleepTrendRangeTag(30)).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.count(sleepTrendChartTag(0)) > 0 }
        compose.onNodeWithTag(sleepTrendChartTag(7)).performScrollTo().assertIsDisplayed()
    }
}
