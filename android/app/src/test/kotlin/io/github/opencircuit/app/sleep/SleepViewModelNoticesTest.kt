package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.store.SyncLogEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the Sleep view model adds around the presenter: the notices are worked out apart from the
 * render path and tagged with their night (a late result never shows under another night, proved by
 * finishing the first night's work LAST), the schedule and the Health Connect switch reach them, and
 * the strip is asked to reach further back only when told to.
 */
class SleepViewModelNoticesTest {

    private val epoch: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC

    private fun nightOn(day: String): SleepNightInput {
        val key = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key,
            inBedStart = key.minusSeconds(4_000), inBedEnd = key.plusSeconds(20_000),
            onset = key, wake = key.plusSeconds(19_000),
            asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
            efficiency = 0.9, sleepScore = 78, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
        )
    }

    private class Source(val byDay: Map<LocalDate?, SleepStored>) : SleepSource {
        val revisions = MutableStateFlow(0L)
        val asked = mutableListOf<LocalDate?>()
        val askedBack = mutableListOf<Int>()
        override fun revisions(): Flow<Long> = revisions
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = load(day, zone, 30)
        override suspend fun load(day: LocalDate?, zone: ZoneId, stripBack: Int): SleepStored {
            asked += day
            askedBack += stripBack
            return byDay.getValue(day)
        }
    }

    private fun stored(day: String, newest: String = "2026-12-06", picked: Boolean = true) =
        SleepStored(nightOn(day), nightOn(newest).night, if (picked) LocalDate.parse(day) else null)

    private fun TestScope.open(
        source: SleepSource,
        session: Flow<TodaySession> = MutableStateFlow(TodaySession(logLoaded = true)),
        saved: SavedStateHandle = SavedStateHandle(),
        schedule: Flow<SleepSchedule> = MutableStateFlow(SleepSchedule()),
        writes: () -> Boolean = { true },
        compute: suspend (SleepNoticeInput) -> SleepNoticeResult = { SleepNotices.compute(it) },
    ): SleepViewModel {
        val vm = SleepViewModel(
            source = source,
            session = session,
            scope = backgroundScope,
            wallClock = { epoch.plusMillis(testScheduler.currentTime) },
            zone = { utc },
            clockTicks = flow { emit(Unit); awaitCancellation() },
            saved = saved,
            schedule = schedule,
            writesSleepToHealthConnect = writes,
            noticeContext = EmptyCoroutineContext,
            computeNotices = compute,
        )
        runCurrent()
        return vm
    }

    private fun entry(finishedAt: Instant, waiting: Int = 0) =
        SyncLogEntry(startedAt = finishedAt.minusSeconds(60), finishedAt = finishedAt, outcome = "COMPLETE", nightsWaiting = waiting)

    @Test
    fun aMissedNightIsReadFromTheSyncLogAndShownAboveTheDetails() = runTest {
        // The newest stored night ended on the 5th; a sync at 07:00 on the 6th (after the 06:30 wake) found none for today.
        val source = Source(mapOf(null to stored("2026-12-05", newest = "2026-12-05", picked = false)))
        val session = MutableStateFlow(TodaySession(log = listOf(entry(Instant.parse("2026-12-06T07:00:00Z"))), logLoaded = true))
        val vm = open(source, session)
        assertEquals(NoticeKind.MISSED, vm.uiState.value.night!!.recency!!.kind)
    }

    @Test
    fun nightsTheLastSyncCouldNotSaveReachTheNotes() = runTest {
        val source = Source(mapOf(null to stored("2026-12-06", picked = false)))
        val session = MutableStateFlow(TodaySession(log = listOf(entry(Instant.parse("2026-12-06T08:30:00Z"), waiting = 2)), logLoaded = true))
        val vm = open(source, session)
        assertEquals(NoticeKind.UNSAVED, vm.uiState.value.night!!.recency!!.kind)
    }

    @Test
    fun onlyTheNewestNightIsJudgedMissedOrNotSynced() = runTest {
        var seen: SleepNoticeInput? = null
        val source = Source(mapOf(LocalDate.parse("2026-12-03") to stored("2026-12-03")))
        val saved = SavedStateHandle().also { it["sleep.day"] = LocalDate.parse("2026-12-03").toEpochDay() }
        open(source, saved = saved, compute = { seen = it; SleepNotices.compute(it) })
        assertFalse(seen!!.isNewest)
        assertEquals(LocalDate.parse("2026-12-03").atStartOfDay(utc).toInstant(), seen.night.night)
    }

    @Test
    fun theScheduleAndTheHealthSwitchReachTheNotices() = runTest {
        val seen = mutableListOf<SleepNoticeInput>()
        val schedule = MutableStateFlow(SleepSchedule(enabled = false))
        val source = Source(mapOf(null to stored("2026-12-06", picked = false)))
        open(source, schedule = schedule, writes = { true }, compute = { seen += it; SleepNotices.compute(it) })
        assertFalse(seen.last().schedule.enabled)
        assertTrue(seen.last().writesSleepToHealthConnect)
        schedule.value = SleepSchedule(enabled = true, bedMinutes = 1380, wakeMinutes = 420)
        runCurrent()
        assertEquals(SleepSchedule(enabled = true, bedMinutes = 1380, wakeMinutes = 420), seen.last().schedule)
    }

    @Test
    fun aNoticeWorkedOutForTheFirstNightNeverShowsUnderTheSecondEvenWhenItFinishesLast() = runTest {
        val a = LocalDate.parse("2026-12-03")
        val b = LocalDate.parse("2026-12-04")
        val source = Source(mapOf(a to stored("2026-12-03"), b to stored("2026-12-04")))
        val gates = mapOf(a.atStartOfDay(utc).toInstant() to CompletableDeferred<Unit>(), b.atStartOfDay(utc).toInstant() to CompletableDeferred<Unit>())
        // Each night's work finishes whenever its gate opens; asking for the second night stops the first's.
        val compute: suspend (SleepNoticeInput) -> SleepNoticeResult = { input ->
            gates.getValue(input.night.night).await()
            SleepNoticeResult(input.night.night, SleepNotice(NoticeKind.MISSED, "for ${input.night.night}"), emptyList())
        }
        val saved = SavedStateHandle().also { it["sleep.day"] = a.toEpochDay() }
        val vm = open(source, saved = saved, compute = compute)
        val states = mutableListOf<SleepUiState>()
        backgroundScope.launch { vm.uiState.collect { states += it } }
        runCurrent()
        assertEquals(a, vm.uiState.value.night!!.day)
        assertNull(vm.uiState.value.night!!.recency, "the first night's notice is not ready yet")

        vm.onAction(SleepAction.SelectNight(b))
        runCurrent()
        assertEquals(b, vm.uiState.value.night!!.day)

        gates.getValue(b.atStartOfDay(utc).toInstant()).complete(Unit)
        runCurrent()
        assertEquals("for ${b.atStartOfDay(utc).toInstant()}", vm.uiState.value.night!!.recency!!.text)

        // The first night's work finishes last.
        gates.getValue(a.atStartOfDay(utc).toInstant()).complete(Unit)
        runCurrent()

        for (s in states) {
            val night = s.night ?: continue
            val notice = night.recency ?: continue
            assertEquals("for ${night.key}", notice.text, "a notice is only ever shown under its own night")
        }
        assertEquals("for ${b.atStartOfDay(utc).toInstant()}", vm.uiState.value.night!!.recency!!.text)
    }

    @Test
    fun aLateResultTaggedForAnotherNightIsNeverShownEvenIfItArrivesAfterTheNightChanged() = runTest {
        val a = LocalDate.parse("2026-12-03")
        val b = LocalDate.parse("2026-12-04")
        val keyA = a.atStartOfDay(utc).toInstant()
        val source = Source(mapOf(a to stored("2026-12-03"), b to stored("2026-12-04")))
        // Whatever night is asked about, the work answers with the FIRST night's result: a late arrival.
        val late = SleepNoticeResult(keyA, SleepNotice(NoticeKind.MISSED, "for the first night"), emptyList())
        val saved = SavedStateHandle().also { it["sleep.day"] = a.toEpochDay() }
        val vm = open(source, saved = saved, compute = { late })
        assertEquals("for the first night", vm.uiState.value.night!!.recency!!.text, "under its own night it shows")
        vm.onAction(SleepAction.SelectNight(b))
        runCurrent()
        assertEquals(b, vm.uiState.value.night!!.day)
        assertNull(vm.uiState.value.night!!.recency, "under the second night the first night's notice is not shown")
    }

    @Test
    fun theStripReachesFurtherBackOnlyWhenAskedAndGoesBackToDefaultOnTheLatestNight() = runTest {
        val source = Source(mapOf(null to stored("2026-12-06", picked = false)))
        val vm = open(source)
        assertEquals(30, source.askedBack.last())
        vm.onAction(SleepAction.LoadEarlier)
        runCurrent()
        assertEquals(60, source.askedBack.last())
        vm.onAction(SleepAction.LoadEarlier)
        runCurrent()
        assertEquals(90, source.askedBack.last())
        vm.onAction(SleepAction.ShowLatest)
        runCurrent()
        assertEquals(30, source.askedBack.last())
    }

    @Test
    fun theScreenIsNeverBlankWhileASyncWritesNightsAndTheStripReloads() = runTest {
        val source = Source(mapOf(null to stored("2026-12-06", picked = false)))
        val vm = open(source)
        val states = mutableListOf<SleepUiState>()
        backgroundScope.launch { vm.uiState.collect { states += it } }
        runCurrent()
        repeat(5) { n ->
            source.revisions.value = n + 1L // a burst of committed writes during a sync
            runCurrent()
        }
        assertTrue(states.isNotEmpty() && states.last().night != null)
        val afterFirstNight = states.dropWhile { it.night == null }
        assertTrue(afterFirstNight.all { it.night != null && !it.loading }, "once a night is shown the screen never goes blank or loading")
    }

    @Test
    fun aRevisionKeepsTheNightAndItsNoticeOnScreenWhileTheReloadRuns() = runTest {
        val source = Source(mapOf(null to stored("2026-12-05", newest = "2026-12-05", picked = false)))
        val session = MutableStateFlow(TodaySession(log = listOf(entry(Instant.parse("2026-12-06T07:00:00Z"))), logLoaded = true))
        val vm = open(source, session)
        assertNotNull(vm.uiState.value.night!!.recency)
        source.revisions.value = 1
        runCurrent()
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.night!!.recency, "the same night keeps its notice through a reload")
    }
}
