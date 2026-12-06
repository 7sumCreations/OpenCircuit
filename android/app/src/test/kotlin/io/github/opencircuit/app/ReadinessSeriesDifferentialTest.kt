package io.github.opencircuit.app

import io.github.opencircuit.app.today.ReadinessSeries
import io.github.opencircuit.app.today.TodayDashboard
import io.github.opencircuit.app.today.TodayLoadTimingTest
import io.github.opencircuit.app.today.TodayRepository
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Readiness over 30 days must price each day exactly as the store's one day reader and the day
 * browser do: over the 365-day timing fixture, each day's inputs taken from the one 30-day window
 * equal `dayActivityInputs` for that day, and each day's score equals the readiness card the day
 * browser shows for it. Two edits reach outside the window's own nights: the night keyed on the day
 * AFTER the last day, edited to end on the last day, and the night keyed on the day BEFORE the
 * first, edited to wake on the first day.
 */
class ReadinessSeriesDifferentialTest {

    private val zone: ZoneId = ZoneOffset.UTC
    private val today: LocalDate = LocalDate.parse("2026-09-30")
    private val lastDay: LocalDate = today.minusDays(10)
    private val firstDay: LocalDate = lastDay.minusDays(29)
    private fun at(day: LocalDate, hour: Int, minute: Int = 0): Instant = day.atTime(hour, minute).atZone(zone).toInstant()
    private val staging = SleepStaging.Summary(Duration.ofHours(6), Duration.ofMinutes(20), Duration.ofHours(4), Duration.ofHours(1), Duration.ofMinutes(60))

    @Test
    fun eachDaysInputsAndScoreEqualTheDayReaderAndTheDayBrowser() = runBlocking {
        val db = StoreFactory.openInMemory()
        try {
            val now = today.atTime(10, 0).atZone(zone).toInstant()
            TodayLoadTimingTest().seed(LocalStore(db), SleepStore(db), now)
            val sleep = SleepStore(db)
            fun keyOf(day: LocalDate) = runBlocking { sleep.sleepSummaries(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant()).single().night }
            check(sleep.applySleepEdit(keyOf(lastDay.plusDays(1)), SleepEdit.Times(at(lastDay, 18), at(lastDay, 18, 20), at(lastDay, 23, 30)), staging, now = now, zone = zone))
            // Woken at 08:00 on the first day: later than that day's own night (06:00), so it is the first day's sleep window.
            check(sleep.applySleepEdit(keyOf(firstDay.minusDays(1)), SleepEdit.Times(at(firstDay.minusDays(1), 23), at(firstDay.minusDays(1), 23, 20), at(firstDay, 8)), staging, now = now, zone = zone))

            val store = LocalStore(db)
            val repository = TodayRepository({ db }, io = Dispatchers.Unconfined)
            val loaded = repository.load(lastDay, zone, 30)
            val window = checkNotNull(loaded.window) { "the 30-day load keeps its window" }
            val days = (0L until 30L).map { firstDay.plusDays(it) }

            for (day in days) {
                assertEquals(store.dayActivityInputs(day, zone), ReadinessSeries.dayInputs(window, day, zone), "inputs of $day")
            }
            // The two edge nights were really in play.
            assertEquals(DateInterval(at(lastDay, 18), at(lastDay, 23, 30)), ReadinessSeries.dayInputs(window, lastDay, zone).sleepWindow, "the night keyed on the day after")
            assertEquals(DateInterval(at(firstDay.minusDays(1), 23), at(firstDay, 8)), ReadinessSeries.dayInputs(window, firstDay, zone).sleepWindow, "the night keyed on the day before")

            val points = ReadinessSeries.points(loaded.trends, window, lastDay, 30, zone)
            assertEquals(days, points.map { it.day })
            assertTrue(points.count { it.score != null } >= 28, "the fixture scores nearly every day, so the comparison prices real work")
            for (point in points) {
                val browsed = repository.load(point.day, zone)
                val card = TodayDashboard.present(browsed.trends, point.day, now, zone, lastSyncAt = now, activity = browsed.activity).readiness
                assertEquals(card?.score, point.score, "readiness of ${point.day} as the day browser shows it")
            }
        } finally {
            db.close()
        }
    }
}
