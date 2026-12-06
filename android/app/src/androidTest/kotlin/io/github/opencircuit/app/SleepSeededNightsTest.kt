package io.github.opencircuit.app

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.SLEEP_EMPTY_TAG
import io.github.opencircuit.app.sleep.SLEEP_NEXT_TAG
import io.github.opencircuit.app.sleep.SLEEP_OSA_TAG
import io.github.opencircuit.app.sleep.SLEEP_PREVIOUS_TAG
import io.github.opencircuit.app.sleep.SLEEP_SKIN_TAG
import io.github.opencircuit.app.sleep.SleepRepository
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepViewModel
import io.github.opencircuit.app.sleep.sleepDayTag
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.OSASpO2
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The Sleep tab over a real store seeded through the store's public API: a night with a sleep-apnea
 * summary, a night two days earlier with a gap between, and a night 40 days old (beyond the strip's
 * first window). Drawn in light and dark; every assertion reads the screen by its text or tag.
 */
@RunWith(AndroidJUnit4::class)
class SleepSeededNightsTest {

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

    private suspend fun save(day: String, score: Int, skin: Double = 0.0) {
        val dayStart = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        val bed = dayStart.minusSeconds(4_000)
        val wake = dayStart.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = score, skinTempC = skin, hypnogram = timeline), now, utc,
        )
    }

    private fun seed(withOsa: Boolean) = runBlocking {
        db = StoreFactory.openInMemory()
        save("2026-10-27", 61)
        save("2026-12-04", 70)
        save("2026-12-06", 78)
        if (withOsa) SleepStore(db).applyOSASummary(OSASpO2.NightSummary(95.0, 88.0, 420.0, 6.5, 12, 7.0), now)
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

    private fun show(dark: Boolean, vm: SleepViewModel) {
        compose.setContent {
            val state = vm.uiState.collectAsState()
            OpenCircuitTheme(dark = dark) { SleepScreen(state.value, vm::onAction) }
        }
    }

    private fun apneaCardAndGapStub(dark: Boolean) {
        seed(withOsa = true)
        show(dark, viewModel())
        compose.waitUntil(10_000) { compose.count(SLEEP_OSA_TAG) > 0 }
        // 5 December has no night: a dashed stub, still tappable, with the empty-night words.
        compose.onNodeWithTag(sleepDayTag(LocalDate.parse("2026-12-05"))).performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_EMPTY_TAG) > 0 }
        compose.onNodeWithText("No sleep stored for", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(sleepDayTag(LocalDate.parse("2026-12-06"))).performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_OSA_TAG) > 0 }
        compose.onNodeWithTag(SLEEP_OSA_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Experimental", substring = true).assertIsDisplayed()
    }

    @Test
    fun theApneaCardShowsInLightAndTheGapDayIsATappableStubWithItsOwnWords() = apneaCardAndGapStub(dark = false)

    @Test
    fun theApneaCardShowsInDarkAndTheGapDayIsATappableStubWithItsOwnWords() = apneaCardAndGapStub(dark = true)

    @Test
    fun aNightWithoutApneaHidesTheCardAndPreviousReachesTheNightFortyDaysBack() {
        seed(withOsa = false)
        val vm = viewModel()
        show(dark = false, vm)
        compose.waitUntil(10_000) { compose.count(SLEEP_SKIN_TAG) > 0 }
        check(compose.count(SLEEP_OSA_TAG) == 0) { "no valid apnea window: the card is not drawn" }
        // Newest is the 6th; previous is the 4th, and previous again reaches the 40-day-old night beyond the strip's window.
        compose.onNodeWithTag(SLEEP_PREVIOUS_TAG).performClick()
        compose.waitUntil(10_000) { vm.uiState.value.night?.day == LocalDate.parse("2026-12-04") }
        compose.onNodeWithTag(SLEEP_PREVIOUS_TAG).performClick()
        compose.waitUntil(10_000) { vm.uiState.value.night?.day == LocalDate.parse("2026-10-27") }
        // The strip scrolls the picked night into view (centred), however far back it is.
        compose.waitUntil(10_000) { compose.count(sleepDayTag(LocalDate.parse("2026-10-27"))) > 0 }
        compose.onNodeWithTag(sleepDayTag(LocalDate.parse("2026-10-27"))).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NEXT_TAG).assertIsDisplayed()
    }
}

private fun ComposeContentTestRule.count(tag: String): Int = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
