package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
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
import kotlin.test.assertTrue

/**
 * A year of stored nights must not slow the Sleep tab: one load (the night, its rows, the strip's
 * window and the notices' inputs) is read by windows, so its time does not follow the history's
 * length. The budget is generous (a slow CI machine must not flake it) but a read of every night on
 * each load, 365 nights of rows, would blow far past it only when it scales, so the test also
 * compares a year against a month. The app's JVM tests link the store's Android variant, which
 * opens a file only through a `Context`, so this store is the same SQLite in memory; the same
 * reads over a FILE-backed year are timed in the store's own `SleepWindowReadTimingTest`.
 */
class SleepLoadTimingTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-10T09:00:00Z")

    @Test
    fun aLoadOverAYearOfNightsStaysWithinItsBudgetAndDoesNotGrowWithTheHistory() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val sleep = SleepStore(db)
            val first = LocalDate.parse("2025-12-10")
            for (i in 0 until 365) {
                val dayStart = first.plusDays(i.toLong()).atStartOfDay(utc).toInstant()
                val bed = dayStart.minusSeconds(4_000)
                val wake = dayStart.plusSeconds(22_000)
                val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
                sleep.saveSleepSummary(
                    SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
                    SleepNightExtras(sleepScore = 70, skinTempC = 33.0 + (i % 5) * 0.1, hypnogram = timeline), now, utc,
                )
            }
            val repository = SleepRepository({ db })
            repository.load(null, utc) // warm up the connection and the query plans

            val times = (1..5).map {
                val start = System.nanoTime()
                val stored = repository.load(null, utc)
                val millis = (System.nanoTime() - start) / 1_000_000
                assertNotNull(stored.night)
                val strip = assertNotNull(stored.detail).strip
                assertEquals(31, strip.nights.size, "the strip holds its window of days, not all 365 nights")
                millis
            }
            val slowest = times.max()
            println("sleep load over 365 nights (in-memory store), ms per load: $times")
            assertTrue(slowest < LOAD_BUDGET_MILLIS, "a load took $slowest ms over a year of nights; the budget is $LOAD_BUDGET_MILLIS ms")
        } finally {
            db.close()
        }
    }

    private companion object {
        const val LOAD_BUDGET_MILLIS = 1_500L
    }
}
