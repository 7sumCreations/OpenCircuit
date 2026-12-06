package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.BacklogPages
import io.github.opencircuit.ringkit.BulkRecord
import io.github.opencircuit.ringkit.CommitPlanner
import io.github.opencircuit.ringkit.NightStager
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import java.io.File
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The two sources of a night edit, compared on nights the archive still covers: the same edit made
 * by re-staging from the archive and made from the stored recording must agree on the asleep and
 * per-stage minutes within [TOLERANCE_MINUTES]. The nights are the kept seven-night synthetic backlog
 * (the demo ring's night is its first), read on the raw record path and staged exactly as a history
 * commit stages them. Every gap is written to `build/reports/sleep-edit-differential.txt`; the
 * largest one is named in the failure message, never hidden by widening the tolerance.
 */
class SleepEditDifferentialTest {

    private val zone = BacklogPages.ZONE
    private val archive: List<BulkRecord> by lazy { BacklogPages.records.map { BulkRecord.of(it)!! } }

    private class Stored(val night: SleepEditSource.Night)

    /** Each night as a history commit stores it: staged from the archive, its recording the ring's. */
    private val storedNights: List<Stored> by lazy {
        val drainedThrough = archive.maxOf { it.date() }.plus(Duration.ofHours(1))
        CommitPlanner.nightsToStage(archive, zone, drainedThrough, stagedThrough = null).mapNotNull { records ->
            val segs = NightStager.stage(records, archive, zone)
            val start = segs.minOfOrNull { it.start } ?: return@mapNotNull null
            val end = segs.maxOf { it.end }
            val asleep = SleepStaging.sleepWindow(segs) ?: return@mapNotNull null
            Stored(
                SleepEditSource.Night(
                    night = start, recorded = SleepEdit.RecordedWindow(start, end, asleep.onset, asleep.wake),
                    current = SleepEdit.Times(start, asleep.onset, asleep.wake), isEdited = false,
                    hypnogram = segs, recordedHypnogram = emptyList(),
                ),
            )
        }
    }

    private fun edits(n: SleepEditSource.Night): Map<String, SleepEdit.Times> {
        val c = n.current
        val m = { minutes: Long -> Duration.ofMinutes(minutes) }
        return linkedMapOf(
            "wake +30 min" to c.copy(sleepWake = c.sleepWake.plus(m(30))),
            "wake -45 min" to c.copy(sleepWake = c.sleepWake.minus(m(45))),
            "bedtime -30 min" to c.copy(inBedStart = c.inBedStart.minus(m(30))),
            "onset +20 min" to c.copy(sleepOnset = c.sleepOnset.plus(m(20))),
            "onset -40 min, wake +60 min" to SleepEdit.Times(c.inBedStart.minus(m(40)), c.sleepOnset.minus(m(40)), c.sleepWake.plus(m(60))),
        )
    }

    private fun provenUnmeasuredAsleepMinutes(e: SleepEditSource.Outcome.Edit): Long =
        e.segments.filter { it.stage in ASLEEP && it.provenance.isProvenUnmeasured }
            .fold(Duration.ZERO) { acc, s -> acc.plus(s.duration) }.toMinutes()

    private fun minutes(s: SleepStaging.Summary) = mapOf(
        "asleep" to s.totalAsleep.toMinutes(), "deep" to s.deep.toMinutes(), "light" to s.light.toMinutes(),
        "rem" to s.rem.toMinutes(), "awake" to s.awake.toMinutes(),
    )

    @Test
    fun everyKeptNightIsArchiveCoveredSoTheComparisonIsReal() {
        assertEquals(7, storedNights.size, "the seven nights of the backlog")
        storedNights.forEach { assertEquals(SleepEditSource.Base.ARCHIVE, SleepEditSource.open(it.night, archive).base) }
        storedNights.forEach { assertEquals(SleepEditSource.Base.STORED_RECORDING, SleepEditSource.open(it.night, emptyList()).base) }
    }

    @Test
    fun reStagingAndTheStoredRecordingAgreeOnTheSameEditWithinTheTolerance() {
        val report = StringBuilder("same edit, re-staged from the archive vs from the stored recording (minutes)\n")
        var largest = 0L
        var largestAt = "none"
        var compared = 0
        var largestLabelGap = 0L
        for ((i, stored) in storedNights.withIndex()) {
            val n = stored.night
            for ((name, times) in edits(n)) {
                val archived = assertIs<SleepEditSource.Outcome.Edit>(
                    SleepEditSource.save(n, times, SleepEditSource.open(n, archive), archive, zone), "night $i, $name, from the archive",
                )
                val fromStored = assertIs<SleepEditSource.Outcome.Edit>(
                    SleepEditSource.save(n, times, SleepEditSource.open(n, emptyList()), emptyList(), zone), "night $i, $name, from the recording",
                )
                assertEquals(SleepEditSource.Base.ARCHIVE, archived.base)
                assertEquals(SleepEditSource.Base.STORED_RECORDING, fromStored.base)
                val a = minutes(archived.summary)
                val b = minutes(fromStored.summary)
                for (k in a.keys) {
                    val gap = kotlin.math.abs(a.getValue(k) - b.getValue(k))
                    if (gap > largest) {
                        largest = gap
                        largestAt = "night $i, $name, $k: archive ${a.getValue(k)} vs stored ${b.getValue(k)}"
                    }
                }
                val provedUnmeasuredA = provenUnmeasuredAsleepMinutes(archived)
                val provedUnmeasuredB = provenUnmeasuredAsleepMinutes(fromStored)
                largestLabelGap = maxOf(largestLabelGap, kotlin.math.abs(provedUnmeasuredA - provedUnmeasuredB))
                report.append("night $i | $name | archive $a | stored $b | asleep minutes labelled proven-unmeasured: archive $provedUnmeasuredA, stored $provedUnmeasuredB\n")
                compared++
            }
        }
        report.append("compared $compared edits; largest gap $largest min ($largestAt); tolerance $TOLERANCE_MINUTES min\n")
        // Reported, not bounded: past the recording's end the stored recording can only say "not
        // measured", where the archive still holds the awake epochs after waking.
        report.append("largest gap in asleep minutes labelled proven-unmeasured: $largestLabelGap min\n")
        File("build/reports").mkdirs()
        File("build/reports/sleep-edit-differential.txt").writeText(report.toString())
        println(report)

        assertEquals(35, compared, "seven nights, five edits each")
        assertTrue(largest <= TOLERANCE_MINUTES, "largest gap $largest min over the $TOLERANCE_MINUTES min tolerance at $largestAt")
    }

    private companion object {
        /** Two epochs of 150 s: the stagings may place a stage boundary one epoch apart at each end. */
        const val TOLERANCE_MINUTES = 5L

        val ASLEEP = setOf(SleepStage.ASLEEP_CORE, SleepStage.ASLEEP_DEEP, SleepStage.ASLEEP_REM)
    }
}
