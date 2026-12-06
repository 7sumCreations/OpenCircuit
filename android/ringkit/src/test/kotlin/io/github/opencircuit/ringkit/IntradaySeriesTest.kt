package io.github.opencircuit.ringkit

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One metric through one day, the kernel the day charts draw from: readings bucketed by the series'
 * own cadence, the line broken wherever a bucket is empty, and the reading nearest a touch.
 *
 * Port of the kernel cases of upstream ios/OpenCircuitKit/Tests/OpenCircuitKitTests/IntradaySeriesTests.swift
 * (@ 2d07e550, the last MIT commit to touch it): 12 of its 17 tests, each under its upstream name,
 * the `// :n` line citing it. The five that cut the day by which device owned each stretch and keep
 * one average per device are not ported (this app drives the ring only); the guard test names them.
 * The day is a fixed UTC day, as upstream's, and every time is synthetic.
 */
class IntradaySeriesTest {

    private val dayStart: Instant = Instant.ofEpochSecond(1_790_553_600) // 2026-09-28 00:00 UTC
    private val day = DateInterval.of(dayStart, Duration.ofSeconds(86_400))
    private fun at(minutes: Double): Instant = dayStart.plusMillis((minutes * 60_000).toLong())
    private fun p(minutes: Double, value: Double) = IntradaySeries.Point(at(minutes), value)
    private fun p(minutes: Int, value: Double) = p(minutes.toDouble(), value)

    // :18
    @Test
    fun aBucketHoldsItsMinMaxAndAverage() {
        val points = listOf(
            p(0, 60.0), p(1, 70.0), p(2, 65.0), p(3, 61.0), p(4, 64.0), // 00:00-00:05
            p(5, 80.0), p(9, 90.0), // 00:05-00:10
        )
        val b = IntradaySeries.buckets(points, day, Duration.ofSeconds(300), dayStart)
        assertEquals(2, b.size)
        assertEquals(at(0.0), b[0].start)
        assertEquals(at(5.0), b[0].end)
        assertEquals(60.0, b[0].min)
        assertEquals(70.0, b[0].max)
        assertEquals(64.0, b[0].mean, 1e-9)
        assertEquals(5, b[0].count)
        assertEquals(80.0, b[1].min)
        assertEquals(90.0, b[1].max)
        assertEquals(85.0, b[1].mean)
        assertEquals(at(7.5), b[1].mid)
    }

    // :31
    @Test
    fun theLineBreaksAtAnEmptyBucketAndNeverBridgesIt() {
        // Per-minute readings 00:00-01:00, the ring off charging 01:00-02:00, back 02:00-03:00.
        val points = (0 until 60).map { p(it, 60.0) } + (120 until 180).map { p(it, 70.0) }
        val series = IntradaySeries.day(points, day)
        assertEquals(Duration.ofSeconds(300), series.bucketWidth, "per-minute data gets 5-minute buckets")
        assertEquals(2, series.runs.size, "the charging hour is a hole, not a straight line")
        assertEquals(at(60.0), series.runs[0].last().end)
        assertEquals(at(120.0), series.runs[1].first().start)
        assertEquals(listOf(12, 12), series.runs.map { it.size })
        // Nothing is drawn inside the gap.
        assertFalse(series.buckets.any { it.end.isAfter(at(60.0)) && it.start.isBefore(at(120.0)) })
    }

    // :48
    @Test
    fun oneMissingBucketIsAlreadyAGap() {
        val points = (0 until 30).filter { it !in 10 until 15 }.map { p(it, 50.0) }
        val runs = IntradaySeries.day(points, day).runs
        assertEquals(2, runs.size)
        assertEquals(at(10.0), runs[0].last().end)
        assertEquals(at(15.0), runs[1].first().start)
    }

    // :56
    @Test
    fun anUnbrokenSeriesIsOneRun() {
        val points = (0 until 1440).map { p(it, 60.0) }
        val runs = IntradaySeries.day(points, day).runs
        assertEquals(1, runs.size)
        assertEquals(288, runs[0].size)
    }

    // :63
    @Test
    fun theBucketWidthFollowsTheDevicesOwnCadence() {
        assertEquals(Duration.ofSeconds(300), IntradaySeries.bucketWidth((0 until 60).map { at(it.toDouble()) }))
        assertEquals(Duration.ofSeconds(600), IntradaySeries.bucketWidth((0 until 60).map { at(it * 5.0) }))
        assertEquals(Duration.ofSeconds(1800), IntradaySeries.bucketWidth((0 until 20).map { at(it * 15.0) }))
        assertEquals(Duration.ofSeconds(3600), IntradaySeries.bucketWidth((0 until 10).map { at(it * 120.0) }))
        assertEquals(Duration.ofSeconds(300), IntradaySeries.bucketWidth(listOf(at(0.0))))
        assertEquals(Duration.ofSeconds(300), IntradaySeries.bucketWidth(emptyList()))
    }

    // :72
    @Test
    fun aFiveMinuteCadenceWithJitterLeavesNoFalseGap() {
        // Every 5 minutes +/- up to 2 minutes: buckets wide enough that none is ever empty.
        val jitter = listOf(0.0, 2.0, -2.0, 1.0, -1.0, 2.0, 0.0, -2.0)
        val points = (0 until 96).map { i -> p(i * 5.0 + 2 + jitter[i % jitter.size], 60.0) }
        val series = IntradaySeries.day(points, day)
        assertTrue(series.bucketWidth >= Duration.ofSeconds(600), "${series.bucketWidth}")
        assertTrue(series.bucketWidth <= Duration.ofSeconds(1200), "${series.bucketWidth}")
        assertEquals(1, series.runs.size, "jitter alone never breaks the line")
    }

    // :82
    @Test
    fun twoCadencesInOneDayKeepTheSparserOneALine() {
        // The ring asleep every 5 minutes 00:00-06:50, awake every 15 minutes 07:30-22:30.
        val night = generateSequence(0.0) { it + 5 }.takeWhile { it < 410 }.map { p(it, 55.0) }.toList()
        val daytime = generateSequence(450.0) { it + 15 }.takeWhile { it <= 1350 }.map { p(it, 75.0) }.toList()
        val series = IntradaySeries.day(night + daytime, day)
        assertEquals(Duration.ofSeconds(1800), series.bucketWidth)
        assertEquals(2, series.runs.size, "one line asleep, one awake, broken only at the real 40-minute hole")
        assertEquals(31, series.runs[1].size)
    }

    // :92
    @Test
    fun anOutageNeverSetsTheWidth() {
        // Per-minute all day except a 3-hour hole.
        val points = (0 until 1440).filter { it !in 600 until 780 }.map { p(it, 60.0) }
        val series = IntradaySeries.day(points, day)
        assertEquals(Duration.ofSeconds(300), series.bucketWidth)
        assertEquals(2, series.runs.size)
    }

    // :145 (the ring-only case: one series over the whole day; upstream's `.ringConn` family and per-device average are not carried)
    @Test
    fun ringOnlyIsOneRingSeriesOverTheWholeDay() {
        val points = (0 until 100).map { p(it * 10, 55.0) }
        val series = IntradaySeries.day(points, day)
        assertEquals(day, series.span)
        assertEquals(points, series.points)
    }

    // :186 (ring-only: the nearest reading, without the device it came from)
    @Test
    fun scrubReadsTheExactNearestReadingAndItsDevice() {
        val series = IntradaySeries.day(listOf(p(590, 61.0), p(601, 73.0), p(700, 64.0)), day)
        assertEquals(p(601, 73.0), IntradaySeries.nearest(at(603.0), series))
        assertEquals(p(590, 61.0), IntradaySeries.nearest(at(589.0), series))
        assertNull(IntradaySeries.nearest(at(0.0), IntradaySeries.day(emptyList(), day)))
    }

    // :196
    @Test
    fun pointsOutsideTheDayAreIgnored() {
        val series = IntradaySeries.day(listOf(p(-1, 99.0), p(10, 60.0), p(1440, 99.0)), day)
        assertEquals(listOf(p(10, 60.0)), series.points)
    }

    // :205
    @Test
    fun aFullStrapDayBucketsQuickly() {
        val hr = (0 until 1440).map { p(it, 60.0 + (it % 37)) }
        val stress = (0 until 288).map { p(it * 5, (it % 100).toDouble()) }
        val t0 = System.nanoTime()
        val hrDay = IntradaySeries.day(hr, day)
        val stressDay = IntradaySeries.day(stress, day)
        val ms = (System.nanoTime() - t0) / 1e6
        assertEquals(288, hrDay.buckets.size)
        assertEquals(144, stressDay.buckets.size, "5-minute stress gets 10-minute buckets")
        println("IntradaySeries load check: 1440 HR + 288 stress bucketed in ${"%.2f".format(java.util.Locale.ROOT, ms)} ms")
        assertTrue(ms < 250, "$ms ms")
    }
}
