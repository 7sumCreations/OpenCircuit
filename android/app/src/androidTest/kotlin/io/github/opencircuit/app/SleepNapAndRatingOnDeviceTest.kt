package io.github.opencircuit.app

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.details.SaveLines
import io.github.opencircuit.app.details.SaveLog
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_ADD_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_SAVE_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_SHEET_TAG
import io.github.opencircuit.app.sleep.SleepEditor
import io.github.opencircuit.app.sleep.SleepRepository
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepViewModel
import io.github.opencircuit.app.sleep.sleepNapChipTag
import io.github.opencircuit.app.sleep.sleepNapRowTag
import io.github.opencircuit.app.sleep.sleepRatingTag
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A nap added, the same nap edited and a night rated, all by tapping the real Sleep screen on a
 * device, over an in-memory store seeded through the store's public API and the app's own sleep
 * writer: the nap shows in the naps row with its times, the edit shows the new start, the rating
 * is read back from the store, and Connection details' save list (the same wording Copy uses) has
 * one line for each save. The Health Connect switch is off, so each save is queued, not written.
 */
@RunWith(AndroidJUnit4::class)
class SleepNapAndRatingOnDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneOffset.UTC
    private val now: Instant = Instant.parse("2026-12-06T15:00:00Z")
    private val night: Instant = LocalDate.parse("2026-12-06").atStartOfDay(utc).toInstant()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val saveLog = SaveLog()
    private lateinit var db: StoreDatabase

    @After
    fun tearDown() {
        scope.cancel()
        if (::db.isInitialized) runBlocking { db.close() }
    }

    private suspend fun seedNight() {
        val bed = night.minusSeconds(4_000)
        val wake = night.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), night, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = 78, hypnogram = timeline), now, utc,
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
        editing = SleepEditor(
            database = { db },
            ringIds = { emptyList() },
            wallClock = { now },
            requestHealthWrite = {},
            healthOn = { false },
            record = saveLog::record,
            io = Dispatchers.IO,
        ),
        healthSwitchOn = { false },
    )

    private fun ComposeContentTestRule.count(tag: String): Int = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun napRow(): String = compose.onNodeWithTag(sleepNapRowTag(0)).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()

    @Test
    fun aNapAddedAndEditedAndANightRatedThroughTheScreenAreStoredAndEachLeavesALine() {
        runBlocking {
            db = StoreFactory.openInMemory()
            seedNight()
        }
        val vm = viewModel()
        compose.setContent {
            val state = vm.uiState.collectAsState()
            OpenCircuitTheme(dark = false) { SleepScreen(state.value, vm::onAction) }
        }
        compose.waitUntil(15_000) { compose.count(SLEEP_HEADLINE_TAG) > 0 }

        // Add a nap: the sheet opens on the last 35 minutes up to now; Save closes it and the row appears.
        compose.onNodeWithTag(SLEEP_NAP_ADD_TAG).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_NAP_SHEET_TAG) > 0 }
        compose.onNodeWithTag(SLEEP_NAP_SAVE_TAG).performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_NAP_SHEET_TAG) == 0 && compose.count(sleepNapRowTag(0)) > 0 }
        assertTrue("the nap's start shows in its row: ${napRow()}", napRow().contains("14:25"))

        // Edit it: the start moves to 13:25 from the pickers; the row shows the new start.
        compose.onNodeWithTag(sleepNapRowTag(0)).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_NAP_SHEET_TAG) > 0 }
        compose.onNodeWithTag(sleepNapChipTag("start")).performClick()
        compose.onNodeWithText("Next").performClick()
        compose.onNode(hasContentDescription("13 hours")).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithTag(SLEEP_NAP_SAVE_TAG).performClick()
        compose.waitUntil(10_000) { compose.count(SLEEP_NAP_SHEET_TAG) == 0 && napRow().contains("13:25") }
        assertTrue("the old start is gone: ${napRow()}", !napRow().contains("14:25"))

        // Rate the night 7: the dot is read back as chosen and the store holds it.
        compose.onNodeWithTag(sleepRatingTag(7)).performScrollTo().performClick()
        compose.waitUntil(10_000) { runBlocking { SleepStore(db).sleepSummary(night, utc)?.feelScore } == 7 }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("7 of 9, your rating")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("7 of 9, your rating")).performScrollTo().assertIsDisplayed()

        // One line in Connection details' save list for each save, newest first, none carrying a value.
        compose.waitUntil(10_000) { saveLog.saves.value.size == 3 }
        assertEquals(listOf(SaveKind.NAP_ADDED, SaveKind.NAP_EDITED, SaveKind.RATED), saveLog.saves.value.map { it.kind })
        val value = SaveLines.value(saveLog.saves.value, utc)
        assertTrue(value, value.contains("sleep rated") && value.contains("nap edited, queued for Health Connect") && value.contains("nap added, queued for Health Connect"))
        assertEquals(3, value.split("; ").size)
    }
}
