package io.github.opencircuit.app

import io.github.opencircuit.app.today.ReadinessRangeUi
import io.github.opencircuit.app.today.ReadinessSeries
import io.github.opencircuit.app.today.TodayAction
import io.github.opencircuit.app.today.TodaySource
import io.github.opencircuit.app.today.TodayStored
import io.github.opencircuit.app.today.TodayViewModel
import io.github.opencircuit.app.today.TodayWindowInputs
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
import kotlin.test.assertNull

/**
 * The readiness card's 1 day / 14 days / 30 days choice: 1 day is the card as it was and computes no
 * series; 14 or 30 computes one from the load already on screen, widening that one load to the
 * range, and the choice survives the activity being recreated.
 */
class TodayReadinessRangeTest {

    private val epoch = Instant.parse("2026-10-21T16:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 10, 21)

    /** Records the window each load asked for. */
    private class WindowSource : TodaySource {
        val windows = mutableListOf<Int>()
        override fun revisions(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun load(day: LocalDate, zone: ZoneId, windowDays: Int): TodayStored {
            windows += windowDays
            return TodayStored(day = day, windowDays = windowDays, window = TodayWindowInputs())
        }
    }

    private class Series {
        val calls = mutableListOf<Pair<LocalDate, Int>>()
        fun compute(stored: TodayStored, day: LocalDate, days: Int, zone: ZoneId): ReadinessRangeUi {
            calls += day to days
            return ReadinessSeries.present((days - 1 downTo 0).map { ReadinessSeries.Point(day.minusDays(it.toLong()), 70) })
        }
    }

    private fun TestScope.open(source: TodaySource, series: Series, saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()): TodayViewModel {
        val vm = TodayViewModel(
            source = source,
            scope = backgroundScope,
            wallClock = { epoch.plusMillis(testScheduler.currentTime) },
            zone = { utc },
            saved = saved,
            readinessSeries = series::compute,
        )
        runCurrent()
        return vm
    }

    @Test
    fun oneDayIsTheCardAsItWasAndComputesNoSeries() = runTest {
        val source = WindowSource()
        val series = Series()
        val vm = open(source, series)

        assertEquals(1, vm.uiState.value.readinessDays)
        assertNull(vm.uiState.value.readinessRange)
        assertEquals(emptyList(), series.calls, "no series on 1 day")
        assertEquals(listOf(14), source.windows)
    }

    @Test
    fun thirtyDaysWidensTheOneLoadAndComputesTheSeriesFromIt() = runTest {
        val source = WindowSource()
        val series = Series()
        val vm = open(source, series)

        vm.onAction(TodayAction.ReadinessRange(30))
        runCurrent()

        assertEquals(30, vm.uiState.value.readinessDays)
        assertEquals(30, vm.uiState.value.readinessRange?.days)
        assertEquals(listOf(14, 30), source.windows, "the one load widens to the range")
        assertEquals(listOf(today to 30), series.calls, "once, from the 30-day load, never from the 14-day one")

        vm.onAction(TodayAction.ReadinessRange(14))
        runCurrent()
        assertEquals(14, vm.uiState.value.readinessRange?.days)
        assertEquals(listOf(14, 30, 14), source.windows)

        vm.onAction(TodayAction.ReadinessRange(1))
        runCurrent()
        assertNull(vm.uiState.value.readinessRange)
        assertEquals(1, vm.uiState.value.readinessDays)
    }

    @Test
    fun anUnknownRangeIsIgnoredAndThePickSurvivesRecreation() = runTest {
        val saved = androidx.lifecycle.SavedStateHandle()
        val vm = open(WindowSource(), Series(), saved)
        vm.onAction(TodayAction.ReadinessRange(7))
        runCurrent()
        assertEquals(1, vm.uiState.value.readinessDays)

        vm.onAction(TodayAction.ReadinessRange(14))
        runCurrent()
        val again = open(WindowSource(), Series(), saved)
        assertEquals(14, again.uiState.value.readinessDays)
        assertEquals(14, again.uiState.value.readinessRange?.days)
    }
}
