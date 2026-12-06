package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepProvenance
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepEditSaveOutcome
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Where a night edit takes its base and its coverage from when the epoch archive no longer holds the
 * night (the archive keeps roughly the last night or two), and the rules every edit keeps whichever
 * base it uses: the picker's range and the validator are the same function of the same inputs, both
 * anchored to the RECORDED times; an unchanged save is no edit; the coverage the sheet was opened
 * with still counts at save time; a night with no recording of its own is the wearer's whole window,
 * and says so. Every night here is built from typed segments, never through the store's builders.
 */
class SleepEditSourceTest {

    private val zone = ZoneOffset.UTC
    private val key = Instant.parse("2026-06-08T00:00:00Z")
    private fun t(text: String): Instant = Instant.parse("2026-06-0${text}Z")
    private val now = Instant.parse("2026-06-10T12:00:00Z")

    // A fully recorded night: in bed 22:00-06:00, asleep 22:30-05:45.
    private val recording = listOf(
        SleepSegment(t("7T22:00:00"), t("8T06:00:00"), SleepStage.IN_BED),
        SleepSegment(t("7T22:00:00"), t("7T22:30:00"), SleepStage.AWAKE),
        SleepSegment(t("7T22:30:00"), t("8T01:00:00"), SleepStage.ASLEEP_CORE),
        SleepSegment(t("8T01:00:00"), t("8T02:30:00"), SleepStage.ASLEEP_DEEP),
        SleepSegment(t("8T02:30:00"), t("8T04:00:00"), SleepStage.ASLEEP_REM),
        SleepSegment(t("8T04:00:00"), t("8T05:45:00"), SleepStage.ASLEEP_CORE),
        SleepSegment(t("8T05:45:00"), t("8T06:00:00"), SleepStage.AWAKE),
    )
    private val recordedWindow = SleepEdit.RecordedWindow(t("7T22:00:00"), t("8T06:00:00"), t("7T22:30:00"), t("8T05:45:00"))
    private val recordedTimes = SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("8T05:45:00"))

    private val unedited = SleepEditSource.Night(
        night = key, recorded = recordedWindow, current = recordedTimes, isEdited = false,
        hypnogram = recording, recordedHypnogram = emptyList(),
    )

    private fun minutes(d: Duration) = d.toMinutes()

    private fun saveEdit(night: SleepEditSource.Night, times: SleepEdit.Times, sheet: SleepEditSource.Sheet = SleepEditSource.open(night, emptyList())) =
        assertIs<SleepEditSource.Outcome.Edit>(SleepEditSource.save(night, times, sheet, archive = emptyList(), zone = zone))

    @Test
    fun withNoArchiveTheEditStartsFromTheStoredRecordingAndItsBoundsTakeNoDataCoverage() {
        val sheet = SleepEditSource.open(unedited, archive = emptyList())

        assertEquals(SleepEditSource.Base.STORED_RECORDING, sheet.base)
        assertNull(sheet.dataCoverage, "no archive, no coverage widening")
        assertEquals(t("7T22:30:00"), sheet.recordedOnset)
        assertEquals(t("8T05:45:00"), sheet.recordedWake)
        assertEquals(
            SleepEdit.bounds(t("7T22:30:00"), t("8T05:45:00"), null, DateInterval(t("7T22:00:00"), t("8T05:45:00"))),
            sheet.bounds,
        )
    }

    @Test
    fun anArchiveGoneNightWithItsWakeExtendedNinetyMinutesPastTheRecordingKeepsItsSleepAndAssertsTheExtension() {
        val edit = saveEdit(unedited, SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("8T07:15:00")))

        assertEquals(SleepEditSource.Base.STORED_RECORDING, edit.base)
        assertEquals(435L + 90L, minutes(edit.summary.totalAsleep), "the recorded 435 asleep minutes plus the 90 the wearer added")
        assertTrue(edit.segments.contains(SleepSegment(t("8T01:00:00"), t("8T02:30:00"), SleepStage.ASLEEP_DEEP)), "the ring's deep sleep is kept as measured")
        assertTrue(edit.segments.contains(SleepSegment(t("8T02:30:00"), t("8T04:00:00"), SleepStage.ASLEEP_REM)), "and its REM")
        val pastTheRecording = edit.segments.filter { it.stage == SleepStage.ASLEEP_CORE && it.start >= t("8T06:00:00") }
        assertEquals(
            listOf(SleepSegment(t("8T06:00:00"), t("8T07:15:00"), SleepStage.ASLEEP_CORE, SleepProvenance.ASSERTED)),
            pastTheRecording,
            "the time past where the recording stopped is the wearer's assertion",
        )
    }

    @Test
    fun aSecondSheetAfterAnEditOffersExactlyTheFirstSheetsLimits() {
        val first = SleepEditSource.open(unedited, archive = emptyList())
        // An edit right to the latest the first sheet offers.
        val times = SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), first.bounds.latest)
        val edit = saveEdit(unedited, times, first)
        val edited = unedited.copy(isEdited = true, current = times, hypnogram = edit.segments, recordedHypnogram = recording)

        val second = SleepEditSource.open(edited, archive = emptyList())

        assertEquals(first.bounds, second.bounds, "the limits are anchored to the recorded times, so they cannot walk outward")
        assertEquals(first.recordedOnset, second.recordedOnset)
        assertEquals(first.recordedWake, second.recordedWake)
    }

    @Test
    fun aReEditOfAnEditedNightStartsFromTheRingsRecordingNotFromTheEdit() {
        val firstTimes = SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("8T08:00:00"))
        val first = saveEdit(unedited, firstTimes)
        val edited = unedited.copy(isEdited = true, current = firstTimes, hypnogram = first.segments, recordedHypnogram = recording)

        val second = saveEdit(edited, SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("8T05:00:00")))

        assertEquals(minutes(Duration.between(t("7T22:30:00"), t("8T05:00:00"))), minutes(second.summary.totalAsleep), "a trim inside the recording")
        val asleep = setOf(SleepStage.ASLEEP_CORE, SleepStage.ASLEEP_DEEP, SleepStage.ASLEEP_REM)
        assertTrue(second.segments.filter { it.stage in asleep }.all { it.provenance == SleepProvenance.MEASURED }, "nothing invented: the first edit's fill is gone")
    }

    @Test
    fun anUnchangedSaveIsNoEdit() {
        val sameMinutes = SleepEdit.Times(t("7T22:00:20"), t("7T22:30:45"), t("8T05:45:10"))

        assertEquals(SleepEditSource.Outcome.Unchanged, SleepEditSource.save(unedited, sameMinutes, SleepEditSource.open(unedited, emptyList()), emptyList(), zone))
    }

    @Test
    fun theCoverageTheSheetWasOpenedWithStillCountsWhenTheArchiveIsPrunedBeforeSave() {
        // A truncated night (asleep 04:00-06:00) whose sheet was opened while the archive held records back to 20:00.
        val shortRecording = listOf(
            SleepSegment(t("8T04:00:00"), t("8T06:00:00"), SleepStage.IN_BED),
            SleepSegment(t("8T04:00:00"), t("8T06:00:00"), SleepStage.ASLEEP_CORE),
        )
        val truncated = SleepEditSource.Night(
            night = key, recorded = SleepEdit.RecordedWindow(t("8T04:00:00"), t("8T06:00:00"), t("8T04:00:00"), t("8T06:00:00")),
            current = SleepEdit.Times(t("8T04:00:00"), t("8T04:00:00"), t("8T06:00:00")), isEdited = false,
            hypnogram = shortRecording, recordedHypnogram = emptyList(),
        )
        val openedWithArchive = SleepEditSource.Sheet(
            recordedOnset = t("8T04:00:00"), recordedWake = t("8T06:00:00"),
            dataCoverage = DateInterval(t("7T20:00:00"), t("8T06:00:00")),
            existingEdit = DateInterval(t("8T04:00:00"), t("8T06:00:00")),
            base = SleepEditSource.Base.ARCHIVE,
        )
        // 20:30 is inside what that sheet offered, and outside the bounds with no coverage at all.
        val times = SleepEdit.Times(t("7T20:30:00"), t("7T21:00:00"), t("8T06:00:00"))
        assertTrue(times.inBedStart >= openedWithArchive.bounds.earliest)
        assertTrue(times.inBedStart < SleepEdit.bounds(t("8T04:00:00"), t("8T06:00:00"), null, openedWithArchive.existingEdit).earliest)

        val edit = assertIs<SleepEditSource.Outcome.Edit>(SleepEditSource.save(truncated, times, openedWithArchive, archive = emptyList(), zone = zone))

        assertEquals(SleepEditSource.Base.STORED_RECORDING, edit.base, "the archive is gone at save time, so the stored recording is the base")
        assertEquals(9L * 60L, minutes(edit.summary.totalAsleep), "never 0: the stored two hours plus the wearer's seven")
    }

    @Test
    fun aLegacyEditedNightWithNoRecordingOfItsOwnIsTheWearersWholeWindowAndSaysSo() {
        val legacy = SleepEditSource.Night(
            night = key, recorded = recordedWindow, current = SleepEdit.Times(t("7T21:00:00"), t("7T21:30:00"), t("8T07:00:00")),
            isEdited = true, hypnogram = listOf(SleepSegment(t("7T21:30:00"), t("8T07:00:00"), SleepStage.ASLEEP_CORE)),
            recordedHypnogram = emptyList(),
        )
        val sheet = SleepEditSource.open(legacy, emptyList())
        assertEquals(SleepEditSource.Base.WHOLE_WINDOW_ASSERTED, sheet.base, "the notice can say the whole window is the wearer's")

        val edit = saveEdit(legacy, SleepEdit.Times(t("7T22:00:00"), t("7T23:00:00"), t("8T06:30:00")), sheet)

        assertEquals(SleepEditSource.Base.WHOLE_WINDOW_ASSERTED, edit.base)
        assertEquals(minutes(Duration.between(t("7T23:00:00"), t("8T06:30:00"))), minutes(edit.summary.totalAsleep), "the whole asleep window is counted")
        assertEquals(
            listOf(SleepSegment(t("7T23:00:00"), t("8T06:30:00"), SleepStage.ASLEEP_CORE, SleepProvenance.ASSERTED)),
            edit.segments.filter { it.stage in setOf(SleepStage.ASLEEP_CORE, SleepStage.ASLEEP_DEEP, SleepStage.ASLEEP_REM) },
            "one asserted span, none of the old edit's timeline reused",
        )
        assertTrue(edit.segments.all { it.provenance == SleepProvenance.ASSERTED }, "nothing in a night with no recording was measured: ${edit.segments}")
    }

    @Test
    fun aNeverEditedNightWithNoTimelineIsTheWholeWindowToo() {
        val bare = unedited.copy(hypnogram = emptyList())

        assertEquals(SleepEditSource.Base.WHOLE_WINDOW_ASSERTED, SleepEditSource.open(bare, emptyList()).base)
    }

    @Test
    fun thePickersRangeAndTheValidatorCannotDisagree() {
        val sheet = SleepEditSource.open(unedited, emptyList())
        val minute = Duration.ofMinutes(1)
        val atEdges = SleepEdit.Times(sheet.bounds.earliest, sheet.bounds.earliest.plus(Duration.ofHours(1)), sheet.bounds.earliest.plus(Duration.ofHours(8)))
        val lateEdge = SleepEdit.Times(sheet.bounds.latest.minus(Duration.ofHours(8)), sheet.bounds.latest.minus(Duration.ofHours(7)), sheet.bounds.latest)

        assertNull(sheet.validate(atEdges), "the earliest the picker offers is accepted")
        assertNull(sheet.validate(lateEdge), "the latest the picker offers is accepted")
        assertEquals(SleepEdit.Invalid.StartBeforeEarliest, sheet.validate(atEdges.copy(inBedStart = sheet.bounds.earliest.minus(minute))))
        assertEquals(SleepEdit.Invalid.EndAfterLatest, sheet.validate(lateEdge.copy(sleepWake = sheet.bounds.latest.plus(minute))))
        assertEquals(SleepEdit.Invalid.TooShort(30), sheet.validate(SleepEdit.Times(t("7T23:00:00"), t("7T23:00:00"), t("7T23:20:00"))), "at least 30 minutes asleep")
    }

    @Test
    fun anInvalidSaveIsRefusedWithTheValidatorsReason() {
        val tooEarly = SleepEdit.Times(t("7T12:00:00"), t("7T22:30:00"), t("8T05:45:00"))

        assertEquals(
            SleepEditSource.Outcome.Rejected(SleepEdit.Invalid.StartBeforeEarliest),
            SleepEditSource.save(unedited, tooEarly, SleepEditSource.open(unedited, emptyList()), emptyList(), zone),
        )
    }

    @Test
    fun throughTheRealStoreASavedEditReopensWithTheSameLimitsAndQueuesItsHealthWrite() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val store = SleepStore(db)
            store.saveSleepSummary(
                SleepStaging.summary(recording), night = key, inBedStart = t("7T22:00:00"), inBedEnd = t("8T06:00:00"),
                sleepOnset = t("7T22:30:00"), sleepWake = t("8T05:45:00"), extras = SleepNightExtras(hypnogram = recording), now = now, zone = zone,
            )
            val night = SleepEditSource.Night.of(assertNotNull(store.sleepSummary(key, zone)))
            val first = SleepEditSource.open(night, emptyList())
            val edit = saveEdit(night, SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), first.bounds.latest), first)

            assertEquals(
                SleepEditSaveOutcome.SAVED,
                store.applySleepEditQueuingHealth(key, edit.times, edit.summary, edit.segments, now, zone),
            )
            val reread = SleepEditSource.Night.of(assertNotNull(store.sleepSummary(key, zone)))

            assertEquals(recording, reread.recordedHypnogram, "the ring's reading is the next edit's base")
            assertEquals(first.bounds, SleepEditSource.open(reread, emptyList()).bounds)
            assertEquals(1, store.pendingSleepReconciles().size)
        } finally {
            db.close()
        }
    }
}
