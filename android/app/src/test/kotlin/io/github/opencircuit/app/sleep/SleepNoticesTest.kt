package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.ExportCoverageWitness
import io.github.opencircuit.ringkit.SleepConfidence
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The notices under a night, from plain values: the coverage reasons (edges read the way the store
 * reads them, never a hand-built verdict), the capture hint, the edited notice, the recency note
 * and the not-saved-yet note, and the rules that decide which of them show together. Times are typed
 * as literals (UTC) so a changed rule fails here, not silently.
 */
class SleepNoticesTest {

    private val utc: ZoneId = ZoneOffset.UTC

    private fun at(text: String): Instant = Instant.parse(text)

    /** In bed 22:45 Sat 5 Dec to 05:47 Sun 6 Dec (7 h 02 m), keyed on the wake day. */
    private fun night(
        inBedStart: Instant = at("2026-12-05T22:45:00Z"),
        inBedEnd: Instant = at("2026-12-06T05:47:00Z"),
        key: Instant = at("2026-12-06T00:00:00Z"),
        asleepMin: Int = 373,
        edited: Boolean = false,
        assertedTagged: Boolean = false,
        measuredInBed: Double = (inBedEnd.epochSecond - inBedStart.epochSecond).toDouble(),
    ) = SleepNightInput(
        night = key,
        inBedStart = inBedStart, inBedEnd = inBedEnd, onset = inBedStart.plusSeconds(1140), wake = inBedEnd.minusSeconds(480),
        asleepMin = asleepMin, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 0,
        hypnogram = emptyList(), isEdited = edited,
        measuredInBedSeconds = measuredInBed,
        measuredAsleepSeconds = if (assertedTagged) 20000.0 else -1.0,
        assertedAsleepSeconds = if (assertedTagged) 1800.0 else -1.0,
        assertedTagged = assertedTagged,
    )

    /** Edges as the repository builds them: the store's three answers, then the readings just after waking. */
    private fun coverage(
        n: SleepNightInput,
        lastBefore: Instant?,
        afterWake: List<Instant>,
        earliest: Instant? = at("2026-11-01T00:00:00Z"),
    ): SleepConfidence.Coverage {
        val edges = ExportCoverageWitness.edges(
            archives = emptyList(),
            storedLastBeforeStart = lastBefore,
            storedFirstAfterEnd = afterWake.minOrNull(),
            storedEarliestRetained = earliest,
            inBedStart = n.inBedStart,
            inBedEnd = n.inBedEnd,
        )
        return SleepCoverage.of(edges, afterWake)
    }

    /** A night whose both edges were witnessed: HR a minute before bed and a minute after waking. */
    private fun witnessed(n: SleepNightInput) = coverage(n, lastBefore = n.inBedStart.minusSeconds(60), afterWake = listOf(n.inBedEnd.plusSeconds(60), n.inBedEnd.plusSeconds(210), n.inBedEnd.plusSeconds(360)))

    private fun input(
        n: SleepNightInput = night(),
        coverage: SleepConfidence.Coverage? = witnessed(n),
        isNewest: Boolean = true,
        schedule: SleepSchedule = SleepSchedule(),
        now: Instant = at("2026-12-06T09:00:00Z"),
        lastSyncAt: Instant? = at("2026-12-06T08:30:00Z"),
        nightsWaiting: Int = 0,
        writes: Boolean = true,
        zone: ZoneId = utc,
    ) = SleepNoticeInput(n, coverage, isNewest, schedule, now, lastSyncAt, nightsWaiting, writes, zone)

    private fun kinds(r: SleepNoticeResult) = r.rows.map { it.kind }

    @Test
    fun aNightWithBothEdgesWitnessedSaysNothing() {
        val r = SleepNotices.compute(input())
        assertEquals(emptyList(), r.rows)
        assertNull(r.recency)
    }

    @Test
    fun theResultIsTaggedWithTheNightItWasComputedFor() {
        val other = night(key = at("2026-12-04T00:00:00Z"))
        assertEquals(at("2026-12-04T00:00:00Z"), SleepNotices.compute(input(other, coverage = null)).nightKey)
        assertEquals(at("2026-12-06T00:00:00Z"), SleepNotices.compute(input()).nightKey)
    }

    @Test
    fun readingsThatResumeTwoHoursAfterWakingGiveTheBackEdgeCaveatWithBothClockTimes() {
        val n = night()
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(60), afterWake = listOf(n.inBedEnd.plusSeconds(7200)))
        val r = SleepNotices.compute(input(n, c))
        assertEquals(listOf(NoticeKind.BACK_EDGE), kinds(r))
        val text = r.rows.single().text
        assertTrue(text.startsWith("Nothing was recorded between 05:47 and 07:47"), text)
        assertTrue(text.contains("2 h"), text)
    }

    @Test
    fun anOldNightGetsTheSameTrailingVerdictFromTheBoundedReadAfterWaking() {
        // A night forty days back: no archive speaks for it, only the store's readings do.
        val n = night(
            inBedStart = at("2026-10-26T22:45:00Z"), inBedEnd = at("2026-10-27T05:47:00Z"), key = at("2026-10-27T00:00:00Z"),
        )
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(60), afterWake = listOf(n.inBedEnd.plusSeconds(7200)), earliest = at("2026-10-01T00:00:00Z"))
        val r = SleepNotices.compute(input(n, c, isNewest = false, now = at("2026-12-06T09:00:00Z")))
        assertEquals(listOf(NoticeKind.BACK_EDGE), kinds(r))
    }

    @Test
    fun aRunPastFiveMinutesAfterWakingMeansTheNightEndedWhileMeasuring() {
        val n = night()
        // Readings every 150 s for 450 s, then nothing for two hours: the run outlasted 300 s, so the wake was witnessed.
        val past = listOf(150L, 300L, 450L, 7650L).map { n.inBedEnd.plusSeconds(it) }
        assertEquals(emptyList(), SleepNotices.compute(input(n, coverage(n, n.inBedStart.minusSeconds(60), past))).rows)
        // Stopping exactly at 300 s does not: the silence after it is the gap that is reported.
        val exact = listOf(150L, 300L, 7500L).map { n.inBedEnd.plusSeconds(it) }
        val r = SleepNotices.compute(input(n, coverage(n, n.inBedStart.minusSeconds(60), exact)))
        assertEquals(listOf(NoticeKind.BACK_EDGE), kinds(r))
        assertTrue(r.rows.single().text.startsWith("Nothing was recorded between 05:52 and 07:52"), r.rows.single().text)
    }

    @Test
    fun noReadingAfterWakingAtAllIsNotACaveat() {
        val n = night()
        assertEquals(emptyList(), SleepNotices.compute(input(n, coverage(n, n.inBedStart.minusSeconds(60), emptyList()))).rows)
    }

    @Test
    fun aRingThatStartedRecordingTwoHoursAfterBedGivesTheFrontEdgeCaveat() {
        val n = night()
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(7200), afterWake = listOf(n.inBedEnd.plusSeconds(60)))
        val r = SleepNotices.compute(input(n, c))
        assertEquals(listOf(NoticeKind.FRONT_EDGE), kinds(r))
        assertTrue(r.rows.single().text.startsWith("22:45 is when the ring started recording again"), r.rows.single().text)
    }

    @Test
    fun bothEdgesGiveTwoRowsTrailingFirst() {
        val n = night()
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(7200), afterWake = listOf(n.inBedEnd.plusSeconds(7200)))
        assertEquals(listOf(NoticeKind.BACK_EDGE, NoticeKind.FRONT_EDGE), kinds(SleepNotices.compute(input(n, c))))
    }

    @Test
    fun aVeryStillContiguousNightGetsTheDurationNote() {
        val n = night(asleepMin = 410)
        val r = SleepNotices.compute(input(n))
        assertEquals(listOf(NoticeKind.DURATION), kinds(r))
        assertTrue(r.rows.single().text.startsWith("Very still night"), r.rows.single().text)
    }

    @Test
    fun aGappedNightNeverGetsTheDurationNote() {
        // The wall-clock span far exceeds the measured in-bed total: the efficiency is a gap artifact, not stillness.
        val n = night(asleepMin = 410, measuredInBed = 14000.0)
        assertEquals(emptyList(), SleepNotices.compute(input(n)).rows)
    }

    /** A night that began three hours and fifteen minutes after the scheduled bedtime and lasted 3 h 30 m. */
    private fun lateNight() = night(
        inBedStart = at("2026-12-06T01:45:00Z"), inBedEnd = at("2026-12-06T05:15:00Z"), asleepMin = 180,
    )

    @Test
    fun aLateStartingShortNightWithTheScheduleOnGetsTheCaptureHintAndItNamesTheTimeSyncedFrom() {
        val n = lateNight()
        val r = SleepNotices.compute(input(n, schedule = SleepSchedule(enabled = true)))
        assertEquals(NoticeKind.CAPTURE, r.rows.first().kind)
        assertTrue(r.rows.first().text.startsWith("Synced only from 01:45 — the rest of the night didn't transfer off the ring."), r.rows.first().text)
    }

    @Test
    fun theCaptureHintNeedsTheScheduleOn() {
        val n = lateNight()
        assertEquals(emptyList(), SleepNotices.compute(input(n, schedule = SleepSchedule(enabled = false))).rows)
    }

    @Test
    fun theCaptureHintAndTheFrontEdgeReasonNeverShowTogether() {
        val n = lateNight()
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(7200), afterWake = listOf(n.inBedEnd.plusSeconds(60)))
        val r = SleepNotices.compute(input(n, c, schedule = SleepSchedule(enabled = true)))
        assertEquals(listOf(NoticeKind.CAPTURE), kinds(r))
    }

    @Test
    fun aTruncatedNightKeepsTheBackEdgeReasonBesideTheCaptureHint() {
        val n = lateNight()
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(7200), afterWake = listOf(n.inBedEnd.plusSeconds(7200)))
        val r = SleepNotices.compute(input(n, c, schedule = SleepSchedule(enabled = true)))
        assertEquals(listOf(NoticeKind.CAPTURE, NoticeKind.BACK_EDGE), kinds(r))
    }

    @Test
    fun aTruncatedNightNeverGetsTheDurationNoteBesideTheCaptureHint() {
        val n = night(inBedStart = at("2026-12-06T01:45:00Z"), inBedEnd = at("2026-12-06T05:15:00Z"), asleepMin = 205)
        val r = SleepNotices.compute(input(n, schedule = SleepSchedule(enabled = true)))
        assertEquals(listOf(NoticeKind.CAPTURE), kinds(r))
    }

    @Test
    fun anEditedNightShowsTheEditedNoticeAndNoCoverageCaveats() {
        val n = night(edited = true, assertedTagged = true)
        val c = coverage(n, lastBefore = n.inBedStart.minusSeconds(7200), afterWake = listOf(n.inBedEnd.plusSeconds(7200)))
        val r = SleepNotices.compute(input(n, c))
        assertEquals(listOf(NoticeKind.EDITED), kinds(r))
        val text = r.rows.single().text
        assertTrue(text.startsWith("We kept the times you set."), text)
        assertTrue(text.contains("Health Connect"), text)
        assertFalse(text.contains("Apple Health"), text)
    }

    @Test
    fun theEditedNoticeDropsItsHealthSentenceWhenSleepIsNotBeingWritten() {
        val n = night(edited = true, assertedTagged = true)
        val text = SleepNotices.compute(input(n, writes = false)).rows.single().text
        assertFalse(text.contains("Health Connect"), text)
        assertFalse(text.contains("Apple Health"), text)
    }

    @Test
    fun anEditedNightThatCarriesNoAssertedTimeStaysSilent() {
        val n = night(edited = true, assertedTagged = false)
        assertEquals(emptyList(), SleepNotices.compute(input(n)).rows)
    }

    @Test
    fun theCaptureHintIsNeverDisplacedByTheEditedNotice() {
        val n = night(
            inBedStart = at("2026-12-06T01:45:00Z"), inBedEnd = at("2026-12-06T05:15:00Z"), asleepMin = 180,
            edited = true, assertedTagged = true,
        )
        val r = SleepNotices.compute(input(n, schedule = SleepSchedule(enabled = true)))
        assertEquals(listOf(NoticeKind.CAPTURE, NoticeKind.EDITED), kinds(r))
    }

    @Test
    fun noCombinationOfFactsEverShowsMoreThanTwoRows() {
        val late = lateNight()
        val everything = coverage(late, lastBefore = late.inBedStart.minusSeconds(7200), afterWake = listOf(late.inBedEnd.plusSeconds(7200)))
        for (edited in listOf(false, true)) for (schedule in listOf(false, true)) for (cov in listOf<SleepConfidence.Coverage?>(null, everything)) {
            val n = night(
                inBedStart = late.inBedStart, inBedEnd = late.inBedEnd, asleepMin = 205, edited = edited, assertedTagged = edited,
            )
            val rows = SleepNotices.compute(input(n, cov, schedule = SleepSchedule(enabled = schedule))).rows
            assertTrue(rows.size <= 2, "edited=$edited schedule=$schedule coverage=${cov != null}: ${rows.map { it.kind }}")
        }
    }

    @Test
    fun withoutCoverageReadsOnlyTheCaptureAndEditedNoticesCanShow() {
        val n = night(asleepMin = 410)
        assertEquals(emptyList(), SleepNotices.compute(input(n, coverage = null)).rows)
    }

    // Recency: only the newest night can be missed or not synced yet.

    private val yesterdaysNight = night(
        inBedStart = at("2026-12-04T22:45:00Z"), inBedEnd = at("2026-12-05T05:47:00Z"), key = at("2026-12-05T00:00:00Z"),
    )

    @Test
    fun aSyncAfterThisMorningsWakeThatStillLeavesNoNightEndingTodayIsAMissedNight() {
        val r = SleepNotices.compute(input(yesterdaysNight, now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T07:00:00Z")))
        assertEquals(NoticeKind.MISSED, r.recency!!.kind)
        assertTrue(r.recency!!.text.startsWith("No sleep recorded for last night."), r.recency!!.text)
    }

    @Test
    fun beforeSuchASyncItIsOnlyNotSyncedYet() {
        val before = SleepNotices.compute(input(yesterdaysNight, now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T06:00:00Z")))
        assertEquals(NoticeKind.NOT_SYNCED, before.recency!!.kind)
        assertTrue(before.recency!!.text.startsWith("Not synced yet."), before.recency!!.text)
        val never = SleepNotices.compute(input(yesterdaysNight, now = at("2026-12-06T09:00:00Z"), lastSyncAt = null))
        assertEquals(NoticeKind.NOT_SYNCED, never.recency!!.kind)
    }

    @Test
    fun aNightThatEndedTodayAndAnEarlyMorningNeverClaimAMiss() {
        assertNull(SleepNotices.compute(input()).recency)
        assertNull(SleepNotices.compute(input(yesterdaysNight, now = at("2026-12-06T05:00:00Z"), lastSyncAt = at("2026-12-06T04:00:00Z"))).recency)
    }

    @Test
    fun anOlderNightIsNeverJudgedMissedOrNotSynced() {
        val r = SleepNotices.compute(input(yesterdaysNight, isNewest = false, now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T07:00:00Z")))
        assertNull(r.recency)
    }

    @Test
    fun theDefaultScheduleJudgesRecencyEvenWhenTheScheduleIsOffAndTheWearersTimesWhenItIsOn() {
        // Default wake 06:30: at 09:00 that is past it, so the miss is called with the schedule off.
        val off = SleepNotices.compute(input(yesterdaysNight, schedule = SleepSchedule(enabled = false), now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T07:00:00Z")))
        assertEquals(NoticeKind.MISSED, off.recency!!.kind)
        // A schedule that wakes at 11:00 puts 09:00 before this morning's wake: nothing is claimed.
        val late = SleepSchedule(enabled = true, bedMinutes = 23 * 60, wakeMinutes = 11 * 60)
        val on = SleepNotices.compute(input(yesterdaysNight, schedule = late, now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T07:00:00Z")))
        assertNull(on.recency)
    }

    @Test
    fun onTheSpringForwardEveningThisMorningsWakeIsStillTheReference() {
        val ny = ZoneId.of("America/New_York")
        // Sun 8 Mar 2026: the clocks went forward at 02:00. Woke 06:10 local (10:10Z), now 22:00 local (02:00Z next day).
        val n = night(
            inBedStart = at("2026-03-08T04:30:00Z"), inBedEnd = at("2026-03-08T10:10:00Z"), key = at("2026-03-08T04:00:00Z"),
        )
        val r = SleepNotices.compute(input(n, coverage = null, now = at("2026-03-09T02:00:00Z"), lastSyncAt = at("2026-03-08T14:00:00Z"), zone = ny))
        assertNull(r.recency)
    }

    @Test
    fun nightsTheLastSyncCouldNotSaveYetOutrankTheMissedAndNotSyncedNotes() {
        val r = SleepNotices.compute(input(yesterdaysNight, now = at("2026-12-06T09:00:00Z"), lastSyncAt = at("2026-12-06T07:00:00Z"), nightsWaiting = 2))
        assertEquals(NoticeKind.UNSAVED, r.recency!!.kind)
        assertTrue(r.recency!!.text.startsWith("2 nights haven't been saved yet"), r.recency!!.text)
        assertTrue(r.recency!!.text.contains("Health Connect"), r.recency!!.text)
        assertFalse(r.recency!!.text.contains("Apple Health"), r.recency!!.text)
        val one = SleepNotices.compute(input(nightsWaiting = 1)).recency!!
        assertTrue(one.text.startsWith("1 night hasn't been saved yet"), one.text)
    }

    @Test
    fun theWaitingNightsNoteBelongsToTheNewestNightOnly() {
        assertNull(SleepNotices.compute(input(isNewest = false, nightsWaiting = 3)).recency)
    }
}
