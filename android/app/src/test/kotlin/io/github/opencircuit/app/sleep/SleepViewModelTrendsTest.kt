package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.ringkit.TrendsEngine
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The trend section as the Sleep tab holds it: it appears once the store has trends, starts on 14
 * days, follows the range the wearer picks (1 day, 14, 30) without another store read, is read again
 * when the store changes, and keeps what it showed when a read fails.
 */
class SleepViewModelTrendsTest {

    private val epoch: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC
    private val last = LocalDate.of(2026, 12, 6)

    private fun night(): SleepNightInput {
        val key = last.atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key, inBedStart = key.minusSeconds(4_000), inBedEnd = key.plusSeconds(20_000), onset = key, wake = key.plusSeconds(19_000),
            asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49, efficiency = 0.9, sleepScore = 78, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
        )
    }

    private fun data(score: Int): SleepTrendsData = SleepTrendsData(
        (13 downTo 0).map { back ->
            TrendsEngine.DailyPoint(date = last.minusDays(back.toLong()).atStartOfDay(utc).toInstant(), sleepScore = if (back == 0) score else 70, sleepMinutes = 400)
        },
        last,
    )

    private class Source(val night: SleepNightInput, var trends: () -> SleepTrendsData?) : SleepSource {
        val revisions = MutableStateFlow(0L)
        var trendReads = 0
        override fun revisions(): Flow<Long> = revisions
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = SleepStored(night, night.night, day)
        override suspend fun trends(zone: ZoneId): SleepTrendsData? {
            trendReads++
            return trends()
        }
    }

    private fun TestScope.open(source: SleepSource): SleepViewModel {
        val vm = SleepViewModel(
            source = source,
            session = MutableStateFlow(TodaySession(logLoaded = true)),
            scope = backgroundScope,
            wallClock = { epoch.plusMillis(testScheduler.currentTime) },
            zone = { utc },
            clockTicks = flow { emit(Unit); awaitCancellation() },
            saved = SavedStateHandle(),
            noticeContext = EmptyCoroutineContext,
        )
        runCurrent()
        return vm
    }

    @Test
    fun theTrendsAppearOnAFortnightAndTheCardsReadTheStoresValues() = runTest {
        val vm = open(Source(night()) { data(score = 78) })

        val trends = assertNotNull(vm.uiState.value.trends)
        assertEquals(14, trends.days)
        assertEquals("78", trends.cards.first { it.title == "Sleep score" }.value)
    }

    @Test
    fun pickingARangeRedrawsTheCardsWithoutAnotherStoreRead() = runTest {
        val source = Source(night()) { data(score = 78) }
        val vm = open(source)
        val reads = source.trendReads

        vm.onAction(SleepAction.SetTrendRange(1))
        runCurrent()
        val one = assertNotNull(vm.uiState.value.trends)
        assertEquals(1, one.days)
        assertNull(one.cards.first { it.title == "Sleep score" }.chart, "one day has no line")

        vm.onAction(SleepAction.SetTrendRange(30))
        runCurrent()
        assertEquals(30, assertNotNull(vm.uiState.value.trends).days)
        assertEquals(reads, source.trendReads, "the thirty days are read once; the range only chooses how many to draw")
    }

    @Test
    fun aRangeThatIsNotOneOfTheThreeIsIgnored() = runTest {
        val vm = open(Source(night()) { data(score = 78) })

        vm.onAction(SleepAction.SetTrendRange(7))
        runCurrent()

        assertEquals(14, assertNotNull(vm.uiState.value.trends).days)
    }

    @Test
    fun aChangeInTheStoreReadsTheTrendsAgain() = runTest {
        var score = 78
        val source = Source(night()) { data(score) }
        val vm = open(source)

        score = 82
        source.revisions.value = 1
        runCurrent()

        assertEquals("82", assertNotNull(vm.uiState.value.trends).cards.first { it.title == "Sleep score" }.value)
    }

    @Test
    fun noTrendsFromTheStoreMeansNoTrendSection() = runTest {
        val vm = open(Source(night()) { null })

        assertNull(vm.uiState.value.trends)
    }

    @Test
    fun aFailedReadKeepsTheTrendsAlreadyShown() = runTest {
        var fail = false
        val source = Source(night()) { if (fail) error("store closed") else data(score = 78) }
        val vm = open(source)

        fail = true
        source.revisions.value = 1
        runCurrent()

        assertEquals("78", assertNotNull(vm.uiState.value.trends).cards.first { it.title == "Sleep score" }.value)
    }
}
