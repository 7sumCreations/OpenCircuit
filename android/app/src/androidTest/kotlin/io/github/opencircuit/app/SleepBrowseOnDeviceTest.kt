package io.github.opencircuit.app

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.SLEEP_NEXT_TAG
import io.github.opencircuit.app.sleep.SLEEP_PICK_TAG
import io.github.opencircuit.app.sleep.SLEEP_PREVIOUS_TAG
import io.github.opencircuit.app.sleep.SleepRepository
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepViewModel
import io.github.opencircuit.app.sleep.sleepDayTag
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Browsing the nights on a device, over an in-memory store seeded through the store's public API
 * with three nights two days apart: the previous and next arrows, a tap on a strip cell and the
 * "Pick a night" calendar each change the night shown, and the headline drawn is that night's.
 */
@RunWith(AndroidJUnit4::class)
class SleepBrowseOnDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneOffset.UTC
    private val now: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: StoreDatabase

    @After
    fun tearDown() {
        scope.cancel()
        if (::db.isInitialized) runBlocking { db.close() }
    }

    private suspend fun save(day: String, score: Int) {
        val dayStart = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        val bed = dayStart.minusSeconds(4_000)
        val wake = dayStart.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = score, hypnogram = timeline), now, utc,
        )
    }

    private fun viewModel() = SleepViewModel(
        source = SleepRepository({ db }),
        session = MutableStateFlow(TodaySession(logLoaded = true)),
        scope = scope,
        wallClock = { now },
        zone = { utc },
        clockTicks = flow { emit(Unit); awaitCancellation() },
        saved = SavedStateHandle(),
    )

    private fun ComposeContentTestRule.count(tag: String): Int = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun day(text: String) = LocalDate.parse(text)

    @Test
    fun previousNextAStripCellAndThePickACalendarEachChangeTheNightShown() {
        runBlocking {
            db = StoreFactory.openInMemory()
            save("2026-12-02", 66)
            save("2026-12-04", 70)
            save("2026-12-06", 78)
        }
        val vm = viewModel()
        compose.setContent {
            val state = vm.uiState.collectAsState()
            OpenCircuitTheme(dark = false) { SleepScreen(state.value, vm::onAction) }
        }
        compose.waitUntil(15_000) { vm.uiState.value.night?.day == day("2026-12-06") && compose.count(SLEEP_HEADLINE_TAG) > 0 }

        val seen = mutableMapOf<LocalDate, String>()
        fun showing(expected: String) {
            compose.waitUntil(10_000) { vm.uiState.value.night?.day == day(expected) }
            compose.waitForIdle()
            val description = vm.uiState.value.night!!.description
            // What is drawn is the night the view model says it is.
            compose.onNodeWithTag(SLEEP_HEADLINE_TAG).assertContentDescriptionEquals(description)
            seen[day(expected)] = description
        }

        showing("2026-12-06")
        // Previous: the night before the newest stored one; Next: back to the newest.
        compose.onNodeWithTag(SLEEP_PREVIOUS_TAG).performClick()
        showing("2026-12-04")
        compose.onNodeWithTag(SLEEP_NEXT_TAG).performClick()
        showing("2026-12-06")

        // A strip cell: a tap on the 2nd shows that night.
        compose.onNodeWithTag(sleepDayTag(day("2026-12-02"))).performClick()
        showing("2026-12-02")

        // The calendar: Pick a night, the 4th, Show this night.
        compose.onNodeWithTag(SLEEP_PICK_TAG).performClick()
        // The calendar's day cells are named by their date in words, e.g. "Friday, December 4, 2026".
        compose.onNode(hasText("December 4, 2026", substring = true)).performClick()
        compose.onNodeWithText("Show this night").performClick()
        showing("2026-12-04")

        assertEquals("three different nights were drawn", 3, seen.values.toSet().size)
    }
}
