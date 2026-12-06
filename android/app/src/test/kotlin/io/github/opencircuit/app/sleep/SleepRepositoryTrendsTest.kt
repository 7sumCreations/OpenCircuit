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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the sleep trend cards read from the real store: one point per stored night with its
 * overnight means taken over that night's in-bed window only, the window ending on the newest
 * night, and nothing at all (not a window of zeros) when no night is stored.
 */
class SleepRepositoryTrendsTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-10T09:00:00Z")

    private fun day(d: String): Instant = LocalDate.parse(d).atStartOfDay(utc).toInstant()

    private suspend fun save(db: StoreDatabase, dayStart: Instant, skinTempC: Double = 0.0, score: Int = 70, stress: Int = 25) {
        val bed = dayStart.minusSeconds(4_000)
        val wake = dayStart.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = score, stressScore = stress, skinTempC = skinTempC, hypnogram = timeline), now, utc,
        )
    }

    /** Stores the readings the way a sync does (oldest first, one batch), so every kind can be seeded. */
    private suspend fun ingest(db: StoreDatabase, vararg readings: Triple<MetricKind, Instant, Double>) {
        val samples = readings.sortedBy { it.second }.map { (kind, at, value) -> QuantitySample(kind, at, value = value) }
        LocalStore(db).ingest(samples, now, utc)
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
    fun noStoredNightIsNoTrendsAtAll() = withStore { _, repo ->
        assertNull(repo.trends(utc))
    }

    @Test
    fun theWindowEndsOnTheNewestNightAndEachNightCarriesItsScoresAndTemperature() = withStore { db, repo ->
        save(db, day("2026-12-04"), score = 66, stress = 30, skinTempC = 36.1)
        save(db, day("2026-12-06"), score = 78, stress = 20, skinTempC = 0.0)

        val data = assertNotNull(repo.trends(utc))

        assertEquals(LocalDate.parse("2026-12-06"), data.endDay)
        val byDay = data.points.associateBy { LocalDate.ofInstant(it.date, utc) }
        assertEquals(setOf(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-06")), byDay.keys, "no point for the night nobody slept")
        assertEquals(66, byDay.getValue(LocalDate.parse("2026-12-04")).sleepScore)
        assertEquals(36.1, byDay.getValue(LocalDate.parse("2026-12-04")).skinTempC)
        assertEquals(20, byDay.getValue(LocalDate.parse("2026-12-06")).stressScore)
    }

    @Test
    fun theOvernightMeansCountOnlyReadingsInsideTheInBedWindow() = withStore { db, repo ->
        val key = day("2026-12-06")
        save(db, key)
        val bed = key.minusSeconds(4_000)
        val wake = key.plusSeconds(22_000)
        ingest(
            db,
            Triple(MetricKind.HEART_RATE, bed.plusSeconds(600), 60.0),
            Triple(MetricKind.HEART_RATE, wake.minusSeconds(600), 70.0),
            Triple(MetricKind.HEART_RATE, bed.minusSeconds(3_600), 150.0),
            Triple(MetricKind.HEART_RATE, wake.plusSeconds(3_600), 150.0),
            Triple(MetricKind.HRV_SDNN, bed.plusSeconds(900), 44.0),
            Triple(MetricKind.SPO2, bed.plusSeconds(900), 0.96),
            Triple(MetricKind.RESPIRATORY_RATE, bed.plusSeconds(900), 15.0),
        )

        // The readings outside the window land on other days as points of their own (no night, so no sleep means).
        val point = assertNotNull(repo.trends(utc)).points.single { LocalDate.ofInstant(it.date, utc) == LocalDate.parse("2026-12-06") }

        assertEquals(65.0, point.sleepHRAvg)
        assertEquals(44.0, point.sleepHRVAvg)
        assertEquals(0.96, point.sleepSpO2Avg)
        assertEquals(15.0, point.sleepRRAvg)
    }

    @Test
    fun aNightWithNoReadingsInItsWindowHasNoMeanNeverAZero() = withStore { db, repo ->
        save(db, day("2026-12-06"))

        val point = assertNotNull(repo.trends(utc)).points.single()

        assertNull(point.sleepHRAvg)
        assertNull(point.sleepHRVAvg)
    }

    @Test
    fun anOldNightBeyondTheWindowIsNotRead() = withStore { db, repo ->
        save(db, day("2026-10-01"), score = 55)
        save(db, day("2026-12-06"), score = 78)

        val data = assertNotNull(repo.trends(utc))

        assertTrue(data.points.none { it.sleepScore == 55 }, "a night two months back is outside the thirty days")
    }
}
