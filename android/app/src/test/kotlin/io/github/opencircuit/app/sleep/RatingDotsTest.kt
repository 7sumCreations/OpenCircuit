package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The rating dots: nine of them, each at least 48 dp, read out as "N of 9", the filled ones up to
 * the rating. A tap goes to the store through the editor as a 1-9 number for the night shown, and
 * is clamped there; a day with no stored night rates nothing and says nothing; the line it leaves
 * for Connection details never carries the number.
 */
class RatingDotsTest {

    private val utc: ZoneId = ZoneOffset.UTC

    @Test
    fun thereAreNineDotsEachAtLeastAsBigAsATouchTarget() {
        assertEquals(9, RatingDots.COUNT)
        assertTrue(RatingDots.MIN_TARGET_DP >= 48)
    }

    @Test
    fun aScreenReaderReadsEachDotAsNOfNineAndNamesTheOneThatIsTheRating() {
        assertEquals("1 of 9", RatingDots.description(1, rating = 0))
        assertEquals("8 of 9", RatingDots.description(8, rating = 7))
        assertEquals("7 of 9, your rating", RatingDots.description(7, rating = 7))
        assertEquals("9 of 9", RatingDots.description(9, rating = 3))
    }

    @Test
    fun theDotsUpToTheRatingAreFilledAndNoneWhenUnrated() {
        assertEquals(listOf(true, true, true, true, true, true, true, false, false), (1..9).map { RatingDots.filled(it, 7) })
        assertTrue((1..9).none { RatingDots.filled(it, 0) })
        assertFalse(RatingDots.filled(1, 0))
    }

    // --- a tap, through the view model ---

    private val now: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val night = SleepNightInput(
        night = Instant.parse("2026-12-06T00:00:00Z"),
        inBedStart = Instant.parse("2026-12-05T22:45:00Z"), inBedEnd = Instant.parse("2026-12-06T05:47:00Z"),
        onset = Instant.parse("2026-12-05T23:04:00Z"), wake = Instant.parse("2026-12-06T05:39:00Z"),
        asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 7,
        hypnogram = emptyList(), isEdited = false,
    )

    private class Source(val stored: SleepStored) : SleepSource {
        override fun revisions(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = stored
    }

    private class Editor : SleepEditing {
        val rated = mutableListOf<Pair<Instant, Int>>()
        override suspend fun openNight(night: Instant, zone: ZoneId): SleepEditSource.Sheet? = null
        override suspend fun saveNight(night: Instant, times: SleepEdit.Times, opened: SleepEditSource.Sheet, zone: ZoneId): NightSave = error("not used")
        override suspend fun addNap(start: Instant, end: Instant, zone: ZoneId): NapSave = error("not used")
        override suspend fun editNap(originalStart: Instant, start: Instant, end: Instant, zone: ZoneId): NapSave = error("not used")
        override suspend fun rate(night: Instant, score: Int, zone: ZoneId): Boolean {
            rated += night to score
            return true
        }
    }

    private fun TestScope.open(editor: Editor?, stored: SleepStored = SleepStored(night, night.night)): SleepViewModel {
        val vm = SleepViewModel(
            source = Source(stored), session = MutableStateFlow(TodaySession(logLoaded = true)), scope = backgroundScope,
            wallClock = { now }, zone = { utc }, saved = SavedStateHandle(), noticeContext = kotlin.coroutines.EmptyCoroutineContext,
            editing = editor,
        )
        runCurrent()
        return vm
    }

    @Test
    fun theNightShownCarriesItsRatingForTheDots() = runTest {
        assertEquals(7, open(Editor()).uiState.value.night!!.rating)
        assertEquals(0, open(Editor(), SleepStored(night.copy(feelScore = 0), night.night)).uiState.value.night!!.rating)
    }

    @Test
    fun aTapRatesTheNightShownWithTheNumberTapped() = runTest {
        val editor = Editor()
        val vm = open(editor)

        vm.onAction(SleepAction.Rate(8))
        runCurrent()

        assertEquals(listOf(night.night to 8), editor.rated)
    }

    @Test
    fun aRatingOutsideOneToNineIsNeverSent() = runTest {
        val editor = Editor()
        val vm = open(editor)

        vm.onAction(SleepAction.Rate(0))
        vm.onAction(SleepAction.Rate(10))
        runCurrent()

        assertEquals(emptyList(), editor.rated)
    }

    @Test
    fun withNoNightShownATapRatesNothing() = runTest {
        val editor = Editor()
        val vm = open(editor, SleepStored(night = null, newestNight = null))

        vm.onAction(SleepAction.Rate(5))
        runCurrent()

        assertEquals(emptyList(), editor.rated)
    }

    // --- stored, through the real store ---

    @Test
    fun theRatingIsStoredOnTheNightAndLeavesALineWithNoNumberInIt() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val bed = Instant.parse("2026-06-18T22:00:00Z")
            val wake = Instant.parse("2026-06-19T06:00:00Z")
            val key = Instant.parse("2026-06-19T00:00:00Z")
            val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_800), wake.minusSeconds(900), SleepStage.ASLEEP_CORE))
            SleepStore(db).saveSleepSummary(
                SleepStaging.summary(timeline), key, bed, wake, bed.plusSeconds(1_800), wake.minusSeconds(900),
                SleepNightExtras(hypnogram = timeline), Instant.parse("2026-06-19T07:00:00Z"), utc,
            )
            val lines = mutableListOf<SaveEvent>()
            val editor = SleepEditor({ db }, { emptyList() }, { Instant.parse("2026-06-19T08:00:00Z") }, {}, { true }, { lines += it }, Dispatchers.Unconfined)

            assertTrue(editor.rate(key, 7, utc))
            assertEquals(7, assertNotNull(SleepStore(db).sleepSummary(key, utc)).feelScore)
            assertEquals(listOf(SaveEvent(SaveKind.RATED, Instant.parse("2026-06-19T08:00:00Z"))), lines)

            assertFalse(editor.rate(Instant.parse("2026-05-01T00:00:00Z"), 5, utc), "a day with no stored night rates nothing")
            assertEquals(1, lines.size, "and says nothing")
            assertEquals(7, assertNotNull(SleepStore(db).sleepSummary(key, utc)).feelScore, "the stored night is untouched")
        } finally {
            db.close()
        }
    }
}
