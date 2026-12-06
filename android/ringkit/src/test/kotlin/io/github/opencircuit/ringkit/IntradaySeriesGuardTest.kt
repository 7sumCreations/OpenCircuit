package io.github.opencircuit.ringkit

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the Kotlin port of the day series adds beyond upstream's tests: bucket edges that hold to the
 * nanosecond, readings before the grid's origin, readings that are not numbers, equal times, ties,
 * a clipped span, and the check that the port holds every upstream kernel test under its name.
 * Every time is synthetic.
 */
class IntradaySeriesGuardTest {

    private val dayStart: Instant = Instant.ofEpochSecond(1_790_553_600)
    private val day = DateInterval.of(dayStart, Duration.ofHours(24))
    private val five = Duration.ofMinutes(5)
    private fun at(minutes: Int): Instant = dayStart.plusSeconds(minutes * 60L)
    private fun p(time: Instant, value: Double) = IntradaySeries.Point(time, value)

    @Test
    fun aReadingOnAnEdgeStartsTheLaterBucketAndOneNanosecondBeforeItEndsTheEarlier() {
        val edge = at(5)
        val b = IntradaySeries.buckets(
            listOf(p(edge.minusNanos(1), 1.0), p(edge, 2.0)), day, five, dayStart,
        )
        assertEquals(2, b.size, "the edge splits them")
        assertEquals(listOf(1.0, 2.0), b.map { it.mean })
        assertEquals(edge, b[0].end)
        assertEquals(edge, b[1].start)
    }

    @Test
    fun aReadingBeforeTheGridOriginFloorsIntoTheBucketBeforeItNotTowardZero() {
        // The span starts an hour before the origin; a reading 1 minute before the origin belongs to
        // the bucket [-5 min, 0), whose index is -1: truncating toward zero would put it in bucket 0.
        val span = DateInterval(dayStart.minusSeconds(3_600), dayStart.plusSeconds(3_600))
        val b = IntradaySeries.buckets(listOf(p(dayStart.minusSeconds(60), 7.0), p(dayStart, 9.0)), span, five, dayStart)
        assertEquals(2, b.size)
        assertEquals(dayStart.minusSeconds(300), b[0].start)
        assertEquals(dayStart, b[0].end)
        assertEquals(7.0, b[0].mean)
        assertEquals(dayStart, b[1].start)
    }

    @Test
    fun aBucketIsClippedToTheSpanItsEdgesFallIn() {
        val span = DateInterval(at(2), at(8))
        val b = IntradaySeries.buckets(listOf(p(at(3), 1.0), p(at(7), 2.0)), span, five, dayStart)
        assertEquals(listOf(at(2) to at(5), at(5) to at(8)), b.map { it.start to it.end })
        assertEquals(at(2).plusSeconds(90), b[0].mid)
    }

    @Test
    fun readingsThatAreNotNumbersAreDroppedAndNeverPoisonABucket() {
        val b = IntradaySeries.buckets(
            listOf(p(at(0), Double.NaN), p(at(1), 60.0), p(at(2), Double.POSITIVE_INFINITY), p(at(3), 70.0)), day, five, dayStart,
        )
        assertEquals(1, b.size)
        assertEquals(2, b[0].count)
        assertEquals(60.0, b[0].min)
        assertEquals(70.0, b[0].max)
        assertEquals(65.0, b[0].mean)
        assertEquals(emptyList(), IntradaySeries.buckets(listOf(p(at(0), Double.NaN)), day, five, dayStart), "a bucket of only NaN is no bucket")
    }

    @Test
    fun anEmptySeriesAndAZeroWidthMakeNothing() {
        val empty = IntradaySeries.day(emptyList(), day)
        assertEquals(emptyList(), empty.buckets)
        assertEquals(emptyList(), empty.runs)
        assertTrue(empty.isEmpty)
        assertEquals(emptyList(), IntradaySeries.buckets(listOf(p(at(0), 1.0)), day, Duration.ZERO, dayStart))
        assertEquals(emptyList(), IntradaySeries.buckets(listOf(p(at(0), 1.0)), day, Duration.ofSeconds(-300), dayStart))
    }

    @Test
    fun oneReadingIsOneBucketAndOneDotRun() {
        val d = IntradaySeries.day(listOf(p(at(12 * 60), 61.0)), day)
        assertEquals(Duration.ofMinutes(5), d.bucketWidth)
        assertEquals(1, d.runs.size)
        assertEquals(1, d.runs[0].size)
        assertEquals(1, d.buckets.single().count)
    }

    @Test
    fun readingsAtTheSameTimeKeepTheOrderGiven() {
        val d = IntradaySeries.day(listOf(p(at(10), 1.0), p(at(5), 9.0), p(at(10), 2.0), p(at(10), 3.0)), day)
        assertEquals(listOf(9.0, 1.0, 2.0, 3.0), d.points.map { it.value })
    }

    @Test
    fun readingsAtTheSameTimeAloneGiveTheNarrowestWidth() {
        assertEquals(Duration.ofMinutes(5), IntradaySeries.bucketWidth(listOf(at(5), at(5), at(5))))
    }

    @Test
    fun theTypicalSpacingIsTheNinetiethPercentileOfTheSpacings() {
        // 11 spacings: ten of 1 minute and one of 30. Index floor(10 * 0.9) = 9 is the largest 1-minute
        // spacing, so the width is 5 minutes; the outage is index 10 and never sets it.
        val times = (0..10).map { at(it) } + at(40)
        assertEquals(Duration.ofMinutes(5), IntradaySeries.bucketWidth(times))
        // With two 30-minute spacings among 11, index 9 is a 30-minute spacing: width 60 minutes.
        val sparse = (0..9).map { at(it) } + at(39) + at(69)
        assertEquals(Duration.ofMinutes(60), IntradaySeries.bucketWidth(sparse))
    }

    @Test
    fun theWidthIsTheSameWhateverOrderTheTimesComeIn() {
        val times = (0 until 40).map { at(it * 15) }
        assertEquals(IntradaySeries.bucketWidth(times), IntradaySeries.bucketWidth(times.reversed()))
    }

    @Test
    fun theNearestReadingOnATieIsTheEarlierOne() {
        val d = IntradaySeries.day(listOf(p(at(10), 1.0), p(at(20), 2.0)), day)
        assertEquals(p(at(10), 1.0), IntradaySeries.nearest(at(15), d))
        assertNull(IntradaySeries.nearest(at(15), IntradaySeries.day(emptyList(), day)))
    }

    @Test
    fun aReadingExactlyAtTheEndOfTheDayIsOutsideIt() {
        val d = IntradaySeries.day(listOf(p(day.end, 1.0), p(day.start, 2.0)), day)
        assertEquals(listOf(2.0), d.points.map { it.value }, "the day is half-open: [start, end)")
    }

    @Test
    fun theBucketsOwnSpanIsHalfOpenSoAReadingOnItsEndIsLeftOutAndOneOnItsStartIsKept() {
        val span = DateInterval(at(2), at(8))
        val b = IntradaySeries.buckets(listOf(p(at(2), 1.0), p(at(8), 9.0)), span, five, dayStart)
        assertEquals(listOf(1.0), b.map { it.max }, "the reading on the span's end belongs to the next span")
        assertEquals(1, b.sumOf { it.count })
    }

    @Test
    fun theTouchedBucketsOfARunMeetEdgeToEdge() {
        val d = IntradaySeries.day((0 until 30).map { p(at(it), 50.0) }, day)
        val run = d.runs.single()
        for (i in 1 until run.size) assertEquals(run[i - 1].end, run[i].start)
    }

    /**
     * The port holds every upstream kernel test once, under its upstream name. The list is the
     * `func test` lines of IntradaySeriesTests.swift @ 2d07e550 that this ring-only port carries, in
     * file order; the Kotlin side is read off the compiled test class, not typed. The five it does not
     * carry cut the day by device ownership or keep one average per device, which this app has no use
     * for: testASwitchGivesTwoSeriesThatMeetAtTheSwitchAndNeverOverlap, testSpansTileTheDayAndFollowEveryEntry,
     * testEachDeviceHasItsOwnAverageAndNeverAMixedOne, testADevicesAverageSpansAllItsStretchesOfTheDay,
     * testADeviceWithNoReadingsHasNoAverage. 12 + 5 = the file's 17.
     */
    @Test
    fun thePortHoldsEveryUpstreamKernelTestOnce() {
        val upstream = listOf(
            "testABucketHoldsItsMinMaxAndAverage", "testTheLineBreaksAtAnEmptyBucketAndNeverBridgesIt",
            "testOneMissingBucketIsAlreadyAGap", "testAnUnbrokenSeriesIsOneRun",
            "testTheBucketWidthFollowsTheDevicesOwnCadence", "testAFiveMinuteCadenceWithJitterLeavesNoFalseGap",
            "testTwoCadencesInOneDayKeepTheSparserOneALine", "testAnOutageNeverSetsTheWidth",
            "testRingOnlyIsOneRingSeriesOverTheWholeDay", "testScrubReadsTheExactNearestReadingAndItsDevice",
            "testPointsOutsideTheDayAreIgnored", "testAFullStrapDayBucketsQuickly",
        )
        assertEquals(12, upstream.size)
        val expected = upstream.map { it.removePrefix("test").replaceFirstChar(Char::lowercaseChar) }.sorted()
        val ported = IntradaySeriesTest::class.java.declaredMethods
            .filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.sorted()
        assertEquals(expected, ported)
    }
}
