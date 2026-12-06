package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepProvenance
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Sleep tab's headline and empty states, from plain [SleepNightInput] values (the store's own
 * night type cannot be built outside the store): asleep time, time in bed, the in-bed bed → wake
 * range, the score with its tier word, the edited tag, and the designed words when no night is
 * stored, the ring never synced, or the picked day has no night.
 */
class SleepPresenterTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-06T09:00:00Z")

    private fun at(text: String): Instant = Instant.parse(text)

    /** A night keyed on Sun 6 Dec, in bed 22:45 Sat to 05:47 Sun (7 h 02 m), asleep 6 h 13 m. */
    private fun night(
        score: Int = 78,
        asleepMin: Int = 373,
        inBedStart: Instant = at("2026-12-05T22:45:00Z"),
        inBedEnd: Instant = at("2026-12-06T05:47:00Z"),
        onset: Instant = at("2026-12-05T23:04:00Z"),
        wake: Instant = at("2026-12-06T05:39:00Z"),
        edited: Boolean = false,
        hypnogram: List<SleepSegment> = listOf(
            SleepSegment(at("2026-12-05T22:45:00Z"), at("2026-12-05T23:04:00Z"), SleepStage.AWAKE),
            SleepSegment(at("2026-12-05T23:04:00Z"), at("2026-12-06T01:00:00Z"), SleepStage.ASLEEP_CORE),
            SleepSegment(at("2026-12-06T01:00:00Z"), at("2026-12-06T01:45:00Z"), SleepStage.ASLEEP_DEEP),
        ),
    ) = SleepNightInput(
        night = at("2026-12-06T00:00:00Z"),
        inBedStart = inBedStart, inBedEnd = inBedEnd, onset = onset, wake = wake,
        asleepMin = asleepMin, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = score, stressScore = 24, feelScore = 0,
        hypnogram = hypnogram, isEdited = edited,
    )

    private fun present(
        stored: SleepStored? = SleepStored(night = night(), newestNight = at("2026-12-06T00:00:00Z")),
        lastSyncAt: Instant? = at("2026-12-06T08:30:00Z"),
        syncKnown: Boolean = true,
        zone: ZoneId = utc,
        at: Instant = now,
    ) = SleepPresenter.present(SleepInput(stored, lastSyncAt, syncKnown, at, zone))

    @Test
    fun theHeadlineSaysAsleepTimeTimeInBedAndTheInBedRangeNotTheAsleepRange() {
        val ui = assertNotNull(present().night)
        assertEquals("6 h 13 m", ui.asleep)
        assertEquals("7 h 02 m in bed", ui.inBed)
        // In bed 22:45 to 05:47, not asleep 23:04 to 05:39.
        assertEquals("22:45 → 05:47", ui.window)
    }

    @Test
    fun theScoreComesWithItsTierWordAndAGlyphSoColourIsNeverTheOnlyCue() {
        assertEquals(78, present().night!!.score)
        assertEquals("Good", present().night!!.tierWord)
        assertEquals("Excellent", present(StoredWith(night(score = 90))).night!!.tierWord)
        assertEquals("Needs improvement", present(StoredWith(night(score = 41))).night!!.tierWord)
        assertNotNull(present().night!!.glyph)
    }

    @Test
    fun aScoreOfZeroMeansNotComputedAndShowsNoScoreAtAll() {
        val ui = present(StoredWith(night(score = 0))).night!!
        assertNull(ui.score)
        assertNull(ui.tierWord)
        assertFalse("out of 100" in ui.description, "no score claimed: ${ui.description}")
    }

    @Test
    fun aNightTheWearerEditedIsTaggedEditedAndAnUneditedOneIsNot() {
        assertTrue(present(StoredWith(night(edited = true))).night!!.edited)
        assertFalse(present().night!!.edited)
    }

    @Test
    fun theNightHeaderNamesBothDatesAndCallsTheNightKeyedTodayLastNight() {
        val ui = present().night!!
        assertEquals("Sat, Dec 5 → Sun, Dec 6", ui.title)
        assertEquals("Last night", ui.subtitle)
        // The same night seen from a later day is not "last night".
        assertNull(present(at = at("2026-12-09T09:00:00Z")).night!!.subtitle)
    }

    @Test
    fun theTimesAreReadInTheZonePassedNotThePhonesDefault() {
        val ui = assertNotNull(present(zone = ZoneOffset.ofHours(2)).night)
        assertEquals("00:45 → 07:47", ui.window)
        assertEquals("Sun, Dec 6", ui.title, "both ends fall on one local date")
    }

    @Test
    fun aNightWithNoUsableInBedWindowShowsTheAsleepTimeAndNoInventedRange() {
        val ui = assertNotNull(present(StoredWith(night(inBedStart = SleepEdit.DISTANT_PAST, inBedEnd = SleepEdit.DISTANT_PAST))).night)
        assertEquals("6 h 13 m", ui.asleep)
        assertNull(ui.window)
        assertNull(ui.inBed)
    }

    @Test
    fun theHypnogramIsOnlyWhatWasStoredAndANightWithoutOneSaysSo() {
        val with = present().night!!
        assertEquals(3, with.hypnogram.size)
        assertTrue(with.hasTimeline)
        val without = present(StoredWith(night(hypnogram = emptyList()))).night!!
        assertFalse(without.hasTimeline)
        assertTrue(without.hypnogram.isEmpty())
    }

    @Test
    fun theStageListHasOneRowPerBlockWithItsStageAndTimes() {
        val rows = present().night!!.stageRows
        assertEquals(
            listOf("Awake · 22:45 – 23:04 · 19m", "Light · 23:04 – 01:00 · 1h 56m", "Deep · 01:00 – 01:45 · 45m"),
            rows,
        )
    }

    @Test
    fun aBlockTheWearerEnteredIsSaidSoInTheStageListNotOnlyShownFaded() {
        val rows = present(
            StoredWith(
                night(
                    hypnogram = listOf(
                        SleepSegment(at("2026-12-05T22:45:00Z"), at("2026-12-05T23:04:00Z"), SleepStage.AWAKE),
                        SleepSegment(at("2026-12-05T23:04:00Z"), at("2026-12-06T01:00:00Z"), SleepStage.ASLEEP_CORE, SleepProvenance.ASSERTED),
                    ),
                ),
            ),
        ).night!!.stageRows
        assertEquals(listOf("Awake · 22:45 – 23:04 · 19m", "Light · 23:04 – 01:00 · 1h 56m · entered by you"), rows)
    }

    @Test
    fun noNightStoredAndNeverSyncedSaysToConnectAndSync() {
        val ui = present(SleepStored(night = null, newestNight = null), lastSyncAt = null)
        assertNull(ui.night)
        val empty = assertNotNull(ui.empty)
        assertEquals("No sleep yet", empty.title)
        assertTrue("sync" in empty.body.lowercase())
        assertFalse(empty.showLatest)
    }

    @Test
    fun noNightStoredAfterASyncSaysTheNightHasNotBeenStagedYet() {
        val empty = assertNotNull(present(SleepStored(night = null, newestNight = null)).empty)
        assertEquals("No night stored yet", empty.title)
    }

    @Test
    fun anUnreadSyncLogNeverClaimsTheRingNeverSynced() {
        val empty = assertNotNull(present(SleepStored(night = null, newestNight = null), lastSyncAt = null, syncKnown = false).empty)
        assertEquals("No night stored yet", empty.title)
    }

    @Test
    fun aPickedDayWithNoNightSaysSoAndOffersTheLatestNight() {
        val empty = assertNotNull(present(SleepStored(night = null, newestNight = at("2026-12-06T00:00:00Z"), day = java.time.LocalDate.parse("2026-12-03"))).empty)
        assertEquals("No sleep stored for Thu, Dec 3", empty.title)
        assertTrue(empty.showLatest)
    }

    @Test
    fun beforeTheFirstLoadTheStateIsLoadingAndNothingElse() {
        val ui = present(stored = null)
        assertTrue(ui.loading)
        assertNull(ui.night)
        assertNull(ui.empty)
    }

    @Test
    fun aLoadedStateIsNeverLoading() {
        assertFalse(present().loading)
        assertFalse(present(SleepStored(night = null, newestNight = null)).loading)
    }

    private fun StoredWith(night: SleepNightInput) = SleepStored(night = night, newestNight = night.night)
}
