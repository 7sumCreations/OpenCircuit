package io.github.opencircuit.store

import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a tile detail's 1 day range reads for ONE day, timed in a FILE-backed store on the JVM host
 * over thirty days of ring-shaped history: a heart-rate reading every five minutes all day, the
 * overnight vitals every two minutes, irregular daytime skin temperatures and hourly step windows.
 * Each of the reads is a range on its table's time index, so the cost follows the day, not the
 * history. Written to `build/reports/one-day-read-timing.txt`; the warm median must stay inside
 * Today's 250 ms first-frame budget.
 */
class OneDayReadTimingTest {

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.parse("2026-09-30")
    private val days = 30

    @Test
    fun oneDaysReadsForTheDetailStayInsideTheFirstFrameBudget() = runBlocking {
        val dir = Files.createTempDirectory("one-day").toFile()
        val db = StoreFactory.openFile(File(dir, "store.db").toPath())
        try {
            val now = today.atTime(23, 0).atZone(zone).toInstant()
            val store = LocalStore(db)
            val random = Random(20261206)
            val tempGaps = listOf(7, 23, 11, 41, 5, 29)
            for (back in days - 1 downTo 0) {
                val dayStart = today.minusDays(back.toLong()).atStartOfDay(zone).toInstant()
                val samples = ArrayList<QuantitySample>(1_500)
                for (i in 0 until 288) samples += QuantitySample(kind = MetricKind.HEART_RATE, start = dayStart.plusSeconds(i * 300L), value = 55.0 + random.nextInt(40))
                for (i in 0 until 240) {
                    val t = dayStart.plusSeconds(i * 120L)
                    samples += QuantitySample(kind = MetricKind.HRV_SDNN, start = t, value = 35.0 + random.nextDouble() * 30)
                    samples += QuantitySample(kind = MetricKind.SPO2, start = t, value = 0.94 + random.nextDouble() * 0.05)
                    samples += QuantitySample(kind = MetricKind.RESPIRATORY_RATE, start = t, value = 12.5 + random.nextDouble() * 4)
                }
                store.ingest(samples, now, zone)
                for (h in 7..22) {
                    val at = dayStart.plusSeconds(h * 3_600L)
                    store.addDailySteps(200L + random.nextInt(900), at, windowStart = at.minusSeconds(3_600), now = now, zone = zone)
                }
                var minute = 20
                var k = 0
                while (minute < 24 * 60) {
                    store.recordDaytimeTemperature(33.0 + random.nextDouble(), dayStart.plusSeconds(minute * 60L))
                    minute += tempGaps[k++ % tempGaps.size]
                }
            }

            val from = today.atStartOfDay(zone).toInstant()
            val to = today.plusDays(1).atStartOfDay(zone).toInstant()
            var readings = 0
            fun oneDay(): Long {
                val t0 = System.nanoTime()
                runBlocking {
                    readings = listOf(MetricKind.HEART_RATE, MetricKind.HRV_SDNN, MetricKind.SPO2, MetricKind.RESPIRATORY_RATE).sumOf { store.samples(it, from, to).size }
                    store.daytimeTemperatures(from, to)
                    store.stepSamples(from, to)
                }
                return (System.nanoTime() - t0) / 1_000_000
            }
            val cold = oneDay()
            val warm = (1..7).map { oneDay() }.sorted()
            val report = buildString {
                appendLine("One day of reads for a tile detail's 1 day range over $days days (file-backed store, JVM host): $readings readings of four kinds, plus temperatures and step windows")
                appendLine("cold: $cold ms; warm (7, sorted): ${warm.joinToString(", ")} ms; median ${warm[3]} ms")
            }
            println(report)
            File("build/reports").mkdirs()
            File("build/reports/one-day-read-timing.txt").writeText(report)
            assertEquals(288 + 3 * 240, readings, "the four reading kinds hold exactly this one day's readings, not the thirty")
            // The warm median is held to the budget; the cold read is recorded, not asserted (a host other sessions share can slow a first read).
            assertTrue(warm[3] <= 250, "warm one-day read ${warm[3]} ms")
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }
}
