package io.github.opencircuit.store

import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reads one Sleep-tab load makes, timed over 365 stored nights in a FILE-backed store on the
 * JVM host: the night asked for and the newest night, the strip's window of days with the count of
 * earlier nights, the day's naps, the three single-row heart-rate reads and the bounded read after
 * waking that judge the recording edges, and the overnight readings over the in-bed window. Each is
 * a range or single-row read on an index, so the cost follows the window, not the year. Written to
 * `build/reports/sleep-window-timing.txt`; the warm median must be at most 250 ms.
 */
class SleepWindowReadTimingTest {

    private val zone = ZoneOffset.UTC
    private val lastDay = LocalDate.parse("2026-09-30")
    private val nights = 365

    @Test
    fun theSleepLoadReadsOverAFileBackedYearStayInsideTheBudget() = runBlocking {
        val dir = Files.createTempDirectory("sleep-window").toFile()
        val db = StoreFactory.openFile(File(dir, "store.db").toPath())
        try {
            val now = lastDay.atTime(10, 0).atZone(zone).toInstant()
            val store = LocalStore(db)
            val sleep = SleepStore(db)
            val random = Random(20261206)
            for (back in nights - 1 downTo 0) {
                val dayStart = lastDay.minusDays(back.toLong()).atStartOfDay(zone).toInstant()
                val bed = dayStart.minusSeconds(2 * 3_600L)
                val wake = dayStart.plusSeconds(6 * 3_600L)
                val samples = ArrayList<QuantitySample>(480)
                for (i in 0 until 240) {
                    val t = bed.plusSeconds(i * 120L)
                    samples += QuantitySample(kind = MetricKind.HEART_RATE, start = t, value = 52.0 + random.nextInt(25))
                    samples += QuantitySample(kind = MetricKind.HRV_SDNN, start = t, value = 35.0 + random.nextDouble() * 30)
                }
                store.ingest(samples, now, zone)
                val hypnogram = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
                sleep.saveSleepSummary(
                    SleepStaging.summary(hypnogram), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
                    SleepNightExtras(skinTempC = 33.5, sleepScore = 75, stressScore = 40, hypnogram = hypnogram), now, zone,
                )
            }

            val center = lastDay.minusDays(200)
            val centerStart = center.atStartOfDay(zone).toInstant()
            var rows = 0
            fun load(): Long {
                val t0 = System.nanoTime()
                runBlocking {
                    val newest = sleep.latestSleepSummary()
                    val shown = sleep.sleepSummaries(centerStart, center.plusDays(1).atStartOfDay(zone).toInstant()).single()
                    val window = sleep.sleepSummaries(center.minusDays(31).atStartOfDay(zone).toInstant(), center.plusDays(31).atStartOfDay(zone).toInstant())
                    val earlier = sleep.nightCount(Instant.EPOCH, center.minusDays(30).atStartOfDay(zone).toInstant())
                    val naps = sleep.naps(centerStart, zone)
                    val before = store.latestSample(MetricKind.HEART_RATE, shown.currentInBedStart)
                    val after = store.earliestSample(MetricKind.HEART_RATE, shown.currentInBedEnd)
                    val oldest = store.earliestSample(MetricKind.HEART_RATE)
                    val postWake = store.samples(MetricKind.HEART_RATE, shown.currentInBedEnd, shown.currentInBedEnd.plusSeconds(300))
                    val overnight = listOf(MetricKind.HEART_RATE, MetricKind.HRV_SDNN)
                        .sumOf { store.samples(it, shown.currentInBedStart, shown.currentInBedEnd.plus(1, ChronoUnit.MILLIS)).size }
                    rows = window.size + naps.size + postWake.size + overnight + earlier.toInt() +
                        listOfNotNull(newest, before, after, oldest).size
                }
                return (System.nanoTime() - t0) / 1_000_000
            }
            val cold = load()
            val warm = (1..5).map { load() }.sorted()
            val report = buildString {
                appendLine("Sleep load reads over $nights nights (file-backed store, JVM host): $rows rows read")
                appendLine("cold: $cold ms; warm (5, sorted): ${warm.joinToString(", ")} ms; warm median ${warm[2]} ms")
            }
            println(report)
            File("build/reports").mkdirs()
            File("build/reports/sleep-window-timing.txt").writeText(report)
            assertEquals(nights.toLong(), sleep.nightCount(Instant.EPOCH, now.plusSeconds(86_400)))
            // The warm median is held to the budget; the cold read is recorded, not asserted.
            assertTrue(warm[2] <= 250, "warm sleep load ${warm[2]} ms")
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }
}
