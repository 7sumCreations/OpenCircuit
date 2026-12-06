package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.InMemoryKeyValues
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.store.SyncLogEntry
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The saved sleep schedule reaching the notices through the real path: preferences, the live
 * schedule, the Sleep view model, the real notices. A night that began long after the scheduled
 * bedtime gets the capture hint only while the schedule is on, and moves with the wearer's bedtime;
 * the missed-night note uses the schedule's times even while the schedule is off; and a relaunch
 * (a new store over the same preferences) shows the saved schedule's effect at once. The times are
 * typed as literals (UTC).
 */
class SleepScheduleNoticesTest {

    private val epoch: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC
    private val values = InMemoryKeyValues()

    /** Keyed on 6 Dec: in bed 01:45 to 05:15 (3 h 30 m recorded), 3 h 15 m after a 22:30 bedtime. */
    private fun lateNight(): SleepNightInput {
        val key = LocalDate.parse("2026-12-06").atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key,
            inBedStart = Instant.parse("2026-12-06T01:45:00Z"), inBedEnd = Instant.parse("2026-12-06T05:15:00Z"),
            onset = Instant.parse("2026-12-06T01:55:00Z"), wake = Instant.parse("2026-12-06T05:10:00Z"),
            asleepMin = 180, deepMin = 40, lightMin = 100, remMin = 40, awakeMin = 20,
            efficiency = 0.9, sleepScore = 60, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
            measuredInBedSeconds = 12_600.0,
        )
    }

    /** Keyed on 5 Dec, the newest stored night: woke 05:00 that morning. */
    private fun yesterdaysNight(): SleepNightInput {
        val key = LocalDate.parse("2026-12-05").atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key,
            inBedStart = Instant.parse("2026-12-04T22:45:00Z"), inBedEnd = Instant.parse("2026-12-05T05:30:00Z"),
            onset = Instant.parse("2026-12-04T23:00:00Z"), wake = Instant.parse("2026-12-05T05:00:00Z"),
            asleepMin = 380, deepMin = 90, lightMin = 200, remMin = 90, awakeMin = 20,
            efficiency = 0.9, sleepScore = 70, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
            measuredInBedSeconds = 24_300.0,
        )
    }

    private class Source(val night: SleepNightInput) : SleepSource {
        override fun revisions(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = SleepStored(night, night.night, day)
    }

    private class Rig(val store: SleepScheduleStore, val vm: SleepViewModel)

    private fun TestScope.open(night: SleepNightInput, sync: Instant? = null, store: SleepScheduleStore = SleepScheduleStore(PrefsAppPrefs(values), log = {})): Rig {
        val log = if (sync == null) emptyList() else listOf(SyncLogEntry(startedAt = sync.minusSeconds(60), finishedAt = sync, outcome = "COMPLETE", nightsWaiting = 0))
        val vm = SleepViewModel(
            source = Source(night),
            session = MutableStateFlow(TodaySession(log = log, logLoaded = true)),
            scope = backgroundScope,
            wallClock = { epoch.plusMillis(testScheduler.currentTime) },
            zone = { utc },
            clockTicks = flow { emit(Unit); awaitCancellation() },
            saved = SavedStateHandle(),
            schedule = store.schedule,
            noticeContext = EmptyCoroutineContext,
        )
        runCurrent()
        return Rig(store, vm)
    }

    private fun Rig.kinds(): List<NoticeKind> = vm.uiState.value.night!!.notices.map { it.kind }

    @Test
    fun theCaptureHintShowsOnlyWhileTheSavedScheduleIsOn() = runTest {
        val rig = open(lateNight())
        assertTrue(NoticeKind.CAPTURE !in rig.kinds(), "off by default: ${rig.kinds()}")

        rig.store.setEnabled(true)
        runCurrent()
        assertEquals(NoticeKind.CAPTURE, rig.vm.uiState.value.night!!.notices.first().kind)
        assertTrue(rig.vm.uiState.value.night!!.notices.first().text.startsWith("Synced only from 01:45"), rig.vm.uiState.value.night!!.notices.first().text)

        rig.store.setEnabled(false)
        runCurrent()
        assertTrue(NoticeKind.CAPTURE !in rig.kinds(), "turned off again: ${rig.kinds()}")
    }

    @Test
    fun theWearersBedtimeDecidesWhetherTheNightLooksCutShort() = runTest {
        val rig = open(lateNight())
        rig.store.setEnabled(true)
        runCurrent()
        assertTrue(NoticeKind.CAPTURE in rig.kinds())

        // A bedtime of 01:30 makes a 01:45 start ordinary.
        rig.store.setBed(1 * 60 + 30)
        runCurrent()

        assertTrue(NoticeKind.CAPTURE !in rig.kinds(), "bedtime 01:30: ${rig.kinds()}")
    }

    @Test
    fun aRelaunchShowsTheSavedScheduleAtOnce() = runTest {
        SleepScheduleStore(PrefsAppPrefs(values), log = {}).setEnabled(true)

        // A new store over the same preferences is what the next launch builds.
        val rig = open(lateNight(), store = SleepScheduleStore(PrefsAppPrefs(values), log = {}))

        assertTrue(NoticeKind.CAPTURE in rig.kinds(), "saved ON survives: ${rig.kinds()}")
    }

    @Test
    fun theMissedNightNoteUsesTheScheduleTimesEvenWhileTheScheduleIsOff() = runTest {
        // At 09:00 on 6 Dec the newest night ended on the 5th; a sync at 07:00 found nothing newer.
        val rig = open(yesterdaysNight(), sync = Instant.parse("2026-12-06T07:00:00Z"))
        assertEquals(NoticeKind.MISSED, rig.vm.uiState.value.night!!.recency!!.kind, "default wake 06:30 has passed")

        // The schedule stays off; only the saved wake time moves to 11:00, after the sync.
        rig.store.setWake(11 * 60)
        runCurrent()

        assertTrue(!rig.store.schedule.value.enabled)
        assertNull(rig.vm.uiState.value.night!!.recency, "wake 11:00 has not passed at 09:00, so nothing is claimed")
    }
}
