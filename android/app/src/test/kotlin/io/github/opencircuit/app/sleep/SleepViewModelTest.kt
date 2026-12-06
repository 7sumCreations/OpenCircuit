package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.SyncLogEntry
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Sleep tab shows what the store holds as soon as it opens and never drops back to an empty,
 * loading state afterwards: while a reload runs, or when one fails, the last values stay. The
 * picked night is kept across a recreated activity. One test runs through the real store (a night
 * saved the way the app saves it comes out as the headline); the rest script the source, so the
 * moments of a reload can be held open.
 */
class SleepViewModelTest {

    private val epoch: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC

    private fun nightOn(day: String, asleepMin: Int = 373, score: Int = 78): SleepNightInput {
        val key = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key,
            inBedStart = key.minusSeconds(1_000), inBedEnd = key.plusSeconds(20_000),
            onset = key, wake = key.plusSeconds(19_000),
            asleepMin = asleepMin, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
            efficiency = 0.9, sleepScore = score, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
        )
    }

    /** A source whose revisions the test drives and whose loads it can hold open. */
    private class ScriptedSource(var stored: SleepStored) : SleepSource {
        val revisions = MutableStateFlow(0L)
        var hold: CompletableDeferred<Unit>? = null
        var fail = false
        val asked = mutableListOf<LocalDate?>()
        override fun revisions(): Flow<Long> = revisions
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored {
            asked += day
            hold?.await()
            if (fail) throw IllegalStateException("disk")
            return stored
        }
    }

    private fun TestScope.open(
        source: SleepSource,
        session: Flow<TodaySession> = MutableStateFlow(TodaySession(logLoaded = true)),
        saved: SavedStateHandle = SavedStateHandle(),
    ): SleepViewModel {
        val vm = SleepViewModel(
            source = source,
            session = session,
            scope = backgroundScope,
            wallClock = { epoch.plusMillis(testScheduler.currentTime) },
            zone = { utc },
            saved = saved,
            noticeContext = kotlin.coroutines.EmptyCoroutineContext,
        )
        runCurrent()
        return vm
    }

    private fun entry(finishedAt: Instant) = SyncLogEntry(startedAt = finishedAt.minusSeconds(60), finishedAt = finishedAt, outcome = "COMPLETE")

    @Test
    fun theStateIsLoadingOnlyUntilTheFirstLoadLands() = runTest {
        val source = ScriptedSource(SleepStored(nightOn("2026-12-06"), nightOn("2026-12-06").night))
        source.hold = CompletableDeferred()
        val vm = open(source)
        assertTrue(vm.uiState.value.loading, "the first load is still running")
        assertNull(vm.uiState.value.night)
        source.hold!!.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.loading)
        assertEquals("6 h 13 m", vm.uiState.value.night!!.asleep)
    }

    @Test
    fun aReloadKeepsThePreviousValuesOnScreenUntilTheNewOnesLand() = runTest {
        val source = ScriptedSource(SleepStored(nightOn("2026-12-06"), nightOn("2026-12-06").night))
        val vm = open(source)
        assertEquals("6 h 13 m", vm.uiState.value.night!!.asleep)

        source.hold = CompletableDeferred()
        source.stored = SleepStored(nightOn("2026-12-06", asleepMin = 400), nightOn("2026-12-06").night)
        source.revisions.value = 1
        runCurrent()
        assertFalse(vm.uiState.value.loading, "never Loading again after the first frame")
        assertEquals("6 h 13 m", vm.uiState.value.night!!.asleep, "the old values stay while the reload runs")

        source.hold!!.complete(Unit)
        runCurrent()
        assertEquals("6 h 40 m", vm.uiState.value.night!!.asleep)
    }

    @Test
    fun aFailedReloadKeepsTheLastValuesAndTheNextRevisionTriesAgain() = runTest {
        val logged = mutableListOf<String>()
        val source = ScriptedSource(SleepStored(nightOn("2026-12-06"), nightOn("2026-12-06").night))
        val vm = SleepViewModel(source, MutableStateFlow(TodaySession(logLoaded = true)), backgroundScope, { epoch }, { utc }, flow { emit(Unit); awaitCancellation() }, { logged += it }, SavedStateHandle(), noticeContext = kotlin.coroutines.EmptyCoroutineContext)
        runCurrent()
        source.fail = true
        source.revisions.value = 1
        runCurrent()
        assertEquals("6 h 13 m", vm.uiState.value.night!!.asleep)
        assertFalse(vm.uiState.value.loading)
        assertTrue(logged.single().startsWith("Sleep could not read the store"), "the failure is logged without values: $logged")

        source.fail = false
        source.stored = SleepStored(nightOn("2026-12-06", asleepMin = 420), nightOn("2026-12-06").night)
        source.revisions.value = 2
        runCurrent()
        assertEquals("7 h 00 m", vm.uiState.value.night!!.asleep)
    }

    @Test
    fun theNightPickedIsLoadedByItsDayAndKeptInTheSavedState() = runTest {
        val saved = SavedStateHandle()
        val source = ScriptedSource(SleepStored(nightOn("2026-12-06"), nightOn("2026-12-06").night))
        val vm = open(source, saved = saved)
        assertEquals(null, source.asked.last(), "no pick: the newest night")

        source.stored = SleepStored(nightOn("2026-12-03", asleepMin = 300), nightOn("2026-12-06").night, LocalDate.parse("2026-12-03"))
        vm.onAction(SleepAction.SelectNight(LocalDate.parse("2026-12-03")))
        runCurrent()
        assertEquals(LocalDate.parse("2026-12-03"), source.asked.last())
        assertEquals("5 h 00 m", vm.uiState.value.night!!.asleep)

        // A recreated activity builds a new view model over the same saved state: same night.
        val again = open(source, saved = saved)
        assertEquals(LocalDate.parse("2026-12-03"), source.asked.last())
        assertEquals("5 h 00 m", again.uiState.value.night!!.asleep)

        again.onAction(SleepAction.ShowLatest)
        runCurrent()
        assertEquals(null, source.asked.last())
    }

    @Test
    fun aNewerNightAppearingKeepsThePickedNightSelected() = runTest {
        val source = ScriptedSource(SleepStored(nightOn("2026-12-03"), nightOn("2026-12-03").night, LocalDate.parse("2026-12-03")))
        val saved = SavedStateHandle().also { it["sleep.day"] = LocalDate.parse("2026-12-03").toEpochDay() }
        val vm = open(source, saved = saved)
        source.stored = SleepStored(nightOn("2026-12-03"), nightOn("2026-12-07").night, LocalDate.parse("2026-12-03"))
        source.revisions.value = 1
        runCurrent()
        assertEquals(LocalDate.parse("2026-12-03"), source.asked.last(), "the reload still asks for the picked night")
        assertEquals(LocalDate.parse("2026-12-03"), vm.uiState.value.night!!.day)
    }

    @Test
    fun theSyncLogDecidesBetweenNeverSyncedAndNothingStagedYet() = runTest {
        val log = MutableStateFlow(TodaySession(logLoaded = true))
        val vm = open(ScriptedSource(SleepStored(null, null)), session = log)
        assertEquals("No sleep yet", vm.uiState.value.empty!!.title)
        log.value = TodaySession(log = listOf(entry(epoch.minusSeconds(600))), logLoaded = true)
        runCurrent()
        assertEquals("No night stored yet", vm.uiState.value.empty!!.title)
    }

    @Test
    fun theClockMovingOnRereadsLastNight() = runTest {
        val source = ScriptedSource(SleepStored(nightOn("2026-12-06"), nightOn("2026-12-06").night))
        val ticks = flow { while (true) { emit(Unit); kotlinx.coroutines.delay(60_000) } }
        val vm = SleepViewModel(source, MutableStateFlow(TodaySession(logLoaded = true)), backgroundScope, { epoch.plusMillis(testScheduler.currentTime) }, { utc }, ticks, {}, SavedStateHandle(), noticeContext = kotlin.coroutines.EmptyCoroutineContext)
        runCurrent()
        assertEquals("Last night", vm.uiState.value.night!!.subtitle)
        advanceTimeBy(16 * 3_600_000L) // past midnight: the night keyed on the 6th is no longer last night
        runCurrent()
        assertNull(vm.uiState.value.night!!.subtitle)
    }

    @Test
    fun aNightSavedTheWayTheAppSavesItComesOutThroughTheRealStoreAsTheHeadline() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val bed = Instant.parse("2026-12-05T22:45:00Z")
            val wake = Instant.parse("2026-12-06T05:47:00Z")
            val timeline = listOf(
                SleepSegment(bed, wake, SleepStage.IN_BED),
                SleepSegment(bed.plusSeconds(1_140), wake.minusSeconds(480), SleepStage.ASLEEP_CORE),
            )
            SleepStore(db).saveSleepSummary(
                SleepStaging.summary(timeline), Instant.parse("2026-12-06T00:00:00Z"), bed, wake, bed.plusSeconds(1_140), wake.minusSeconds(480),
                SleepNightExtras(sleepScore = 78, hypnogram = timeline), epoch, utc,
            )
            val job = Job()
            val scope = CoroutineScope(job + Dispatchers.Default)
            val vm = SleepViewModel(
                SleepRepository({ db }), MutableStateFlow(TodaySession(logLoaded = true)), scope, { epoch }, { utc },
                flow { emit(Unit); awaitCancellation() }, {}, SavedStateHandle(),
            )
            val state = withTimeout(10_000) { vm.uiState.first { !it.loading } }
            val night = assertNotNull(state.night)
            assertEquals("22:45 → 05:47", night.window)
            assertEquals(78, night.score)
            assertEquals("Good", night.tierWord)
            assertTrue(night.hasTimeline)
            job.cancel()
        } finally {
            db.close()
        }
    }
}
