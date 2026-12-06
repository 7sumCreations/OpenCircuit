package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.runBlocking
import java.io.File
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
 * What the Sleep tab reads beside a night, through the real store: the overnight means over the
 * in-bed window only, the skin temperature against the earlier nights, the day's naps, the
 * recording edges (the bounded read after waking included, so a night of any age is judged), and
 * the night strip as a window of days with the nearest stored nights either side, never every
 * stored night at once.
 */
class SleepRepositoryDetailTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-10T09:00:00Z")

    private fun day(d: String): Instant = LocalDate.parse(d).atStartOfDay(utc).toInstant()

    /** Saves a night keyed on [dayStart]: in bed 4 000 s before it to 22 000 s after, asleep from 20 minutes in. */
    private suspend fun save(db: StoreDatabase, dayStart: Instant, skinTempC: Double = 0.0, score: Int = 70) {
        val bed = dayStart.minusSeconds(4_000)
        val wake = dayStart.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = score, skinTempC = skinTempC, hypnogram = timeline), now, utc,
        )
    }

    private suspend fun sample(db: StoreDatabase, kind: MetricKind, at: Instant, value: Double) {
        LocalStore(db).insertLiveSamples(listOf(QuantitySample(kind, at, value = value)), now = now)
    }

    private fun withStore(block: suspend (StoreDatabase, SleepRepository) -> Unit) = runBlocking {
        val db = StoreFactory.openInMemory()
        try {
            block(db, SleepRepository({ db }))
        } finally {
            db.close()
        }
    }

    @Test
    fun theOvernightMeansCountOnlyReadingsInsideTheInBedWindow() = withStore { db, repo ->
        val key = day("2026-12-06")
        save(db, key)
        val bed = key.minusSeconds(4_000)
        val wake = key.plusSeconds(22_000)
        // Inside: 60 and 70 bpm. Outside: a reading an hour before bed and one an hour after waking.
        sample(db, MetricKind.HEART_RATE, bed.plusSeconds(600), 60.0)
        sample(db, MetricKind.HEART_RATE, wake.minusSeconds(600), 70.0)
        sample(db, MetricKind.HEART_RATE, bed.minusSeconds(3_600), 150.0)
        sample(db, MetricKind.HEART_RATE, wake.plusSeconds(3_600), 150.0)
        sample(db, MetricKind.SPO2, bed.plusSeconds(900), 0.96)
        val detail = assertNotNull(repo.load(null, utc, 30).detail)
        assertEquals(65.0, detail.overnight.heartRate)
        assertEquals(0.96, detail.overnight.spo2)
        assertNull(detail.overnight.hrv, "no HRV reading in the window is no average, never zero")
        assertNull(detail.overnight.respiratory)
    }

    @Test
    fun aNightWithNoValidApneaWindowCarriesNoApneaSummaryAndOneWithWindowsDoes() = withStore { db, repo ->
        save(db, day("2026-12-05"))
        save(db, day("2026-12-06"))
        assertNull(assertNotNull(repo.load(null, utc, 30).night).osa, "no valid window: nothing to show")
        SleepStore(db).applyOSASummary(io.github.opencircuit.ringkit.OSASpO2.NightSummary(95.0, 88.0, 420.0, 6.5, 12, 7.0), now)
        val osa = assertNotNull(assertNotNull(repo.load(null, utc, 30).night).osa)
        assertEquals(12, osa.validWindows)
        assertEquals(88.0, osa.minSpO2)
        assertNull(assertNotNull(repo.load(LocalDate.parse("2026-12-05"), utc, 30).night).osa, "the earlier night has none")
    }

    @Test
    fun theSkinTemperatureIsReportedAgainstTheEarlierNightsOnceThreeExist() = withStore { db, repo ->
        for ((i, d) in listOf("2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05").withIndex()) save(db, day(d), skinTempC = 35.0 + i * 0.0)
        save(db, day("2026-12-06"), skinTempC = 35.4)
        val skin = assertNotNull(repo.load(null, utc, 30).detail).skin
        assertEquals(35.4, skin.nightlyC)
        assertEquals(35.0, skin.baselineC)
        assertEquals(0.4, skin.offsetC!!, 1e-9)
        assertTrue(skin.anyNightHasTemp)
        assertEquals(5, skin.offsets.size, "every night with a temperature in the last two weeks, against the same usual")
    }

    @Test
    fun withFewerThanThreeEarlierNightsThereIsATemperatureButNoUsual() = withStore { db, repo ->
        save(db, day("2026-12-05"), skinTempC = 35.0)
        save(db, day("2026-12-06"), skinTempC = 35.4)
        val skin = assertNotNull(repo.load(null, utc, 30).detail).skin
        assertEquals(35.4, skin.nightlyC)
        assertNull(skin.baselineC)
        assertNull(skin.offsetC)
        assertTrue(skin.offsets.isEmpty())
    }

    @Test
    fun aNightWithNoTemperatureHasNoSkinFigureAndNoNightHasOneMeansNoSkinAtAll() = withStore { db, repo ->
        save(db, day("2026-12-06"))
        val skin = assertNotNull(repo.load(null, utc, 30).detail).skin
        assertNull(skin.nightlyC)
        assertFalse(skin.anyNightHasTemp)
    }

    @Test
    fun theDaysNapsAreListedEarliestFirstWithWhoMadeThem() = withStore { db, repo ->
        save(db, day("2026-12-06"))
        val store = SleepStore(db)
        store.addManualNap(Instant.parse("2026-12-06T13:30:00Z"), Instant.parse("2026-12-06T14:05:00Z"), now, utc)
        store.addManualNap(Instant.parse("2026-12-06T10:15:00Z"), Instant.parse("2026-12-06T10:50:00Z"), now, utc)
        val naps = assertNotNull(repo.load(null, utc, 30).detail).naps
        assertEquals(listOf(Instant.parse("2026-12-06T10:15:00Z"), Instant.parse("2026-12-06T13:30:00Z")), naps.map { it.start })
        assertTrue(naps.all { it.manuallyAdded && !it.edited })
        assertEquals(35, naps.first().asleepMin)
    }

    @Test
    fun anOldNightGetsItsTrailingVerdictFromTheReadingsAfterWakingAlone() = withStore { db, repo ->
        // Forty days back, no archive, a reading a minute before bed and the run starting two hours after waking.
        val key = day("2026-10-27")
        save(db, key)
        val wake = key.plusSeconds(22_000)
        sample(db, MetricKind.HEART_RATE, key.minusSeconds(4_060), 55.0)
        sample(db, MetricKind.HEART_RATE, wake.plusSeconds(7_200), 80.0)
        val repoAtNow = repo
        val coverage = assertNotNull(assertNotNull(repoAtNow.load(LocalDate.parse("2026-10-27"), utc, 30).detail).coverage)
        assertEquals(listOf(wake.plusSeconds(7_200)), coverage.measurementsAfterEnd)
        val rows = SleepNotices.compute(
            SleepNoticeInput(SleepNightInput.of(requireNotNull(SleepStore(db).latestSleepSummary())), coverage, false, SleepSchedule(), now, null, 0, true, utc),
        ).rows
        assertEquals(listOf(NoticeKind.BACK_EDGE), rows.map { it.kind })
    }

    @Test
    fun theStripIsAWindowOfDaysAroundTheNightWithItsNeighboursAndNeverEveryNight() = withStore { db, repo ->
        for (d in listOf("2026-10-27", "2026-11-20", "2026-12-03", "2026-12-05", "2026-12-06")) save(db, day(d))
        val strip = assertNotNull(repo.load(null, utc, 30).detail).strip
        // 30 days back from 6 Dec reaches 6 Nov: 20 Nov, 3, 5 and 6 Dec are in; 27 Oct is not.
        assertEquals(LocalDate.parse("2026-11-06"), strip.from)
        assertEquals(LocalDate.parse("2026-12-06"), strip.to)
        assertEquals(listOf("2026-11-20", "2026-12-03", "2026-12-05", "2026-12-06").map { day(it) }, strip.nights.map { it.night })
        assertEquals(day("2026-12-05"), strip.previous)
        assertNull(strip.next)
        assertTrue(strip.hasEarlier, "27 Oct is stored before the window")
    }

    @Test
    fun askingForMoreDaysBackReachesAFortyDayOldNightAndStopsHavingEarlier() = withStore { db, repo ->
        for (d in listOf("2026-10-27", "2026-12-06")) save(db, day(d))
        assertFalse(assertNotNull(repo.load(null, utc, 30).detail).strip.nights.any { it.night == day("2026-10-27") })
        val wider = assertNotNull(repo.load(null, utc, 60).detail).strip
        assertTrue(wider.nights.any { it.night == day("2026-10-27") })
        assertFalse(wider.hasEarlier)
    }

    @Test
    fun theNearestNeighbourIsFoundBeyondTheWindowWhenTheWindowHoldsNone() = withStore { db, repo ->
        for (d in listOf("2026-09-01", "2026-12-06")) save(db, day(d))
        val strip = assertNotNull(repo.load(null, utc, 30).detail).strip
        assertEquals(day("2026-09-01"), strip.previous, "a 96-day gap is still stepped across")
        val old = assertNotNull(repo.load(LocalDate.parse("2026-09-01"), utc, 30).detail).strip
        assertEquals(day("2026-12-06"), old.next)
        assertNull(old.previous)
    }

    @Test
    fun aPickedDayWithNoNightStillGetsAStripAndItsNeighbours() = withStore { db, repo ->
        for (d in listOf("2026-12-01", "2026-12-06")) save(db, day(d))
        val stored = repo.load(LocalDate.parse("2026-12-03"), utc, 30)
        assertNull(stored.night)
        val strip = assertNotNull(stored.detail).strip
        assertEquals(day("2026-12-01"), strip.previous)
        assertEquals(day("2026-12-06"), strip.next)
        assertTrue(strip.nights.size == 2)
    }

    @Test
    fun nothingStoredMeansNoDetail() = withStore { _, repo ->
        val stored = repo.load(null, utc, 30)
        assertNull(stored.night)
        assertNull(stored.detail)
    }

    @Test
    fun theReposReadsAreWindowedNeverTheWholeHistory() {
        // A source scan: the load must not call the all-nights or the whole-latest-N reads.
        val source = File("src/main/kotlin/io/github/opencircuit/app/sleep/SleepRepository.kt").readText()
        assertFalse(source.contains("allSummaries"), "the repository must read windows, not every night")
        assertFalse(source.contains("recentSleepSummaries"), "the repository must read windows, not the latest N")
    }
}
