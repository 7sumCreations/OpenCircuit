package io.github.opencircuit.app.today

import io.github.opencircuit.app.InMemoryKeyValues
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.today.TodayTile.Metric
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hiding and showing on Today, through the real view model over real preferences: a switch saves at
 * once and shows at once, a new view model over the same preferences (a restart) has it before its
 * first frame, a damaged saved value hides nothing, every tile hidden is a state of its own, hiding
 * never touches the order, and none of it writes a line in the diagnostics.
 */
class TodayHiddenTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val epoch: Instant = Instant.parse("2026-10-21T09:00:00Z")
    private val values = InMemoryKeyValues()
    private val logged = mutableListOf<String>()

    private class Source : TodaySource {
        val open = CompletableDeferred<Unit>().apply { complete(Unit) }
        override fun revisions(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun load(day: LocalDate, zone: ZoneId, windowDays: Int): TodayStored {
            open.await()
            return TodayStored(day = day, windowDays = windowDays)
        }
    }

    private fun TestScope.vm() = TodayViewModel(
        source = Source(),
        scope = backgroundScope,
        wallClock = { epoch.plusMillis(testScheduler.currentTime) },
        zone = { zone },
        log = { logged += it },
        saved = androidx.lifecycle.SavedStateHandle(),
        prefs = PrefsAppPrefs(values),
    )

    @Test
    fun nothingIsHiddenByDefault() = runTest {
        val vm = vm()
        runCurrent()

        assertEquals(DashboardHidden(), vm.uiState.value.hidden)
        assertEquals(0, vm.uiState.value.hidden.count)
    }

    @Test
    fun hidingASectionOrATileIsShownAtOnceAndSaved() = runTest {
        val vm = vm()
        runCurrent()

        vm.onAction(TodayAction.SetSectionHidden(DashboardSection.GOALS, hidden = true))
        vm.onAction(TodayAction.SetTileHidden(Metric.SKIN_TEMP, hidden = true))
        runCurrent()

        assertEquals(DashboardHidden(sections = setOf(DashboardSection.GOALS), tiles = setOf(Metric.SKIN_TEMP)), vm.uiState.value.hidden)
        assertEquals(2, vm.uiState.value.hidden.count)
        assertEquals("section:goals,tile:skin_temp", values.string("today.hidden.v1"))
    }

    @Test
    fun showingAgainRemovesItAndWritesTheShorterSet() = runTest {
        val vm = vm()
        runCurrent()
        vm.onAction(TodayAction.SetTileHidden(Metric.SLEEP, hidden = true))
        vm.onAction(TodayAction.SetTileHidden(Metric.STEPS, hidden = true))
        runCurrent()

        vm.onAction(TodayAction.SetTileHidden(Metric.SLEEP, hidden = false))
        runCurrent()

        assertEquals(DashboardHidden(tiles = setOf(Metric.STEPS)), vm.uiState.value.hidden)
        assertEquals("tile:steps", values.string("today.hidden.v1"))
    }

    @Test
    fun aNewViewModelOverTheSamePreferencesHasItBeforeItsFirstFrame() = runTest {
        val first = vm()
        runCurrent()
        first.onAction(TodayAction.SetSectionHidden(DashboardSection.CALORIES, hidden = true))
        first.onAction(TodayAction.SetTileHidden(Metric.HRV, hidden = true))
        runCurrent()

        val again = vm().uiState.value

        assertTrue(again.loading, "nothing loaded yet: this is the very first state")
        assertEquals(DashboardHidden(sections = setOf(DashboardSection.CALORIES), tiles = setOf(Metric.HRV)), again.hidden)
    }

    @Test
    fun aDamagedSavedValueHidesNothing() = runTest {
        for (damaged in listOf("{\"x\":1}", ",,,", "garbage", "section:hero")) {
            values.putString("today.hidden.v1", damaged)
            assertEquals(DashboardHidden(), vm().uiState.value.hidden, damaged)
        }
        values.putRaw("today.hidden.v1", 42)
        assertEquals(DashboardHidden(), vm().uiState.value.hidden, "a value of the wrong type")
    }

    @Test
    fun everyTileHiddenIsOneHiddenTileEachAndTheSectionStaysUnhidden() = runTest {
        val vm = vm()
        runCurrent()

        for (metric in Metric.entries) vm.onAction(TodayAction.SetTileHidden(metric, hidden = true))
        runCurrent()

        val state = vm.uiState.value
        assertEquals(Metric.entries.toSet(), state.hidden.tiles)
        assertEquals(8, state.hidden.count)
        assertTrue(DashboardSection.METRICS !in state.hidden.sections)
        assertEquals(Metric.entries.toList(), state.tileOrder, "hiding never reorders")
    }

    @Test
    fun hidingNeverTouchesTheOrderAndAMoveNeverTouchesWhatIsHidden() = runTest {
        val vm = vm()
        runCurrent()

        vm.onAction(TodayAction.SetSectionHidden(DashboardSection.READINESS, hidden = true))
        runCurrent()
        assertEquals(null, values.string("today.sectionOrder.v1"))
        assertEquals(null, values.string("today.tileOrder.v1"))

        vm.onAction(TodayAction.MoveSection(DashboardSection.CALORIES, -1))
        runCurrent()
        assertEquals("section:readiness", values.string("today.hidden.v1"))
        assertEquals(listOf(DashboardSection.READINESS, DashboardSection.GOALS, DashboardSection.CALORIES, DashboardSection.METRICS), vm.uiState.value.sections, "a hidden section keeps its place")
    }

    @Test
    fun resettingTheOrderLeavesWhatIsHiddenHidden() = runTest {
        val vm = vm()
        runCurrent()
        vm.onAction(TodayAction.SetSectionHidden(DashboardSection.GOALS, hidden = true))
        vm.onAction(TodayAction.MoveSection(DashboardSection.CALORIES, -1))

        vm.onAction(TodayAction.ResetOrder)
        runCurrent()

        assertEquals(DashboardHidden(sections = setOf(DashboardSection.GOALS)), vm.uiState.value.hidden)
    }

    @Test
    fun aSavedChangeWritesNoDiagnosticsLineAndAFailedSaveSaysSoOnce() = runTest {
        val vm = vm()
        runCurrent()

        vm.onAction(TodayAction.SetSectionHidden(DashboardSection.GOALS, hidden = true))
        vm.onAction(TodayAction.SetTileHidden(Metric.STEPS, hidden = true))
        vm.onAction(TodayAction.SetTileHidden(Metric.STEPS, hidden = false))
        runCurrent()
        assertEquals(emptyList(), logged, "layout is a preference, not data")

        values.failWrites = true
        vm.onAction(TodayAction.SetSectionHidden(DashboardSection.CALORIES, hidden = true))
        runCurrent()
        assertEquals(1, logged.size)
        assertTrue(DashboardSection.CALORIES in vm.uiState.value.hidden.sections, "kept for this run")
    }

    @Test
    fun hidingWhatIsAlreadyHiddenWritesNothing() = runTest {
        val vm = vm()
        runCurrent()
        vm.onAction(TodayAction.SetTileHidden(Metric.HRV, hidden = true))
        runCurrent()
        values.failWrites = true

        vm.onAction(TodayAction.SetTileHidden(Metric.HRV, hidden = true))
        runCurrent()

        assertEquals(emptyList(), logged, "no change, no write, no failed-write line")
    }
}
