package io.github.opencircuit.app

import io.github.opencircuit.app.ui.charts.HourlyBars
import io.github.opencircuit.app.ui.charts.IntradayGeometry
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.IntradaySeries
import io.github.opencircuit.store.StepSample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One day of one metric as the detail's 1 day view draws it, in the unit box (x 0 → 1 across the day,
 * y 0 at the top): runs of two or more buckets are lines, one lone bucket is a dot, an empty bucket
 * is a gap that no line crosses. Steps are bars, one per hour with steps. Every fixture is a day at
 * the ring's real density, built from raw points (never through the production presenter).
 */
class IntradayDetailTest {

    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val date: LocalDate = LocalDate.of(2026, 10, 21)
    private val dayStart: Instant = date.atStartOfDay(zone).toInstant()
    private val span = DateInterval(dayStart, date.plusDays(1).atStartOfDay(zone).toInstant())
    private val dayMinutes = 24 * 60.0

    private fun minute(m: Int, value: Double) = IntradaySeries.Point(dayStart.plusSeconds(m * 60L), value)

    /** A reading every five minutes all day (288), 60 + a small repeating wave, minus the minutes in [except]. */
    private fun everyFiveMinutes(except: IntRange? = null): List<IntradaySeries.Point> =
        (0 until 288).map { it * 5 }.filter { except == null || it !in except }.map { minute(it, 60.0 + it / 5 % 7) }

    private fun geometry(points: List<IntradaySeries.Point>) = IntradayGeometry.of(IntradaySeries.day(points, span))

    @Test
    fun aFullDayOfFiveMinuteReadingsIsOneUnbrokenLineAndNoDots() {
        val g = geometry(everyFiveMinutes())
        assertEquals(1, g.lines.size)
        assertEquals(emptyList(), g.dots)
        // Ten-minute buckets (twice the ring's spacing): 144 of them across the day, left to right.
        assertEquals(144, g.lines.single().size)
        assertTrue(g.lines.single().zipWithNext().all { (a, b) -> b.x > a.x }, "x only moves right")
        assertTrue(g.lines.single().all { it.x in 0f..1f && it.y in 0f..1f }, "everything sits inside the box")
    }

    @Test
    fun anHourWithNoReadingsIsAGapAndNoLineCrossesIt() {
        // Nothing from 12:00 to 12:59 (the ring was off for an hour).
        val g = geometry(everyFiveMinutes(except = 720..779))
        assertEquals(2, g.lines.size, "the line is cut in two")
        val noon = (12 * 60 / dayMinutes).toFloat()
        val one = (13 * 60 / dayMinutes).toFloat()
        assertTrue(g.lines[0].last().x < noon, "the first run ends before noon: ${g.lines[0].last().x}")
        assertTrue(g.lines[1].first().x >= one - 0.001f, "the second starts after one o'clock: ${g.lines[1].first().x}")
        // Inside a run neighbours are one bucket (ten minutes) apart, never the whole gap.
        val tenMinutes = (10 / dayMinutes).toFloat()
        for (line in g.lines) assertTrue(line.zipWithNext().all { (a, b) -> b.x - a.x <= tenMinutes * 1.01f }, "no segment spans the gap")
    }

    @Test
    fun aLoneReadingAmongGapsIsADotNotALine() {
        val morning = (480..540 step 5).map { minute(it, 62.0) }
        val g = geometry(morning + minute(900, 75.0))
        assertEquals(1, g.lines.size)
        assertEquals(1, g.dots.size)
        // The dot sits where the reading was taken (15:00), to within the bucket it falls in.
        assertEquals(900 / dayMinutes, g.dots.single().x.toDouble(), 10 / dayMinutes)
        assertTrue(g.dots.single().y < g.lines.single().first().y, "75 is higher than 62, and y grows downward, so the dot sits above the line")
    }

    @Test
    fun oneReadingForTheWholeDayIsADotAndNothingElse() {
        val g = geometry(listOf(minute(600, 64.0)))
        assertEquals(emptyList(), g.lines)
        assertEquals(1, g.dots.size)
    }

    @Test
    fun aDayWithNoReadingsDrawsNothing() {
        val g = geometry(emptyList())
        assertEquals(emptyList(), g.lines)
        assertEquals(emptyList(), g.dots)
        assertEquals(emptyList(), g.ticks)
    }

    @Test
    fun anIrregularSkinTemperatureDayStaysInsideTheBoxInTimeOrder() {
        // Readings 7, 23, 11, 41, 5 and 29 minutes apart in turn: no steady cadence at all.
        val gaps = listOf(7, 23, 11, 41, 5, 29)
        var at = 20
        val points = ArrayList<IntradaySeries.Point>()
        var i = 0
        while (at < 24 * 60) {
            points += minute(at, 33.0 + (i % 5) * 0.1)
            at += gaps[i % gaps.size]
            i++
        }
        val g = geometry(points)
        val drawn = g.lines.flatten() + g.dots
        assertTrue(drawn.isNotEmpty())
        assertTrue(drawn.all { it.x in 0f..1f && it.y in 0f..1f }, "inside the box")
        for (line in g.lines) assertTrue(line.zipWithNext().all { (a, b) -> b.x > a.x }, "each line runs left to right")
        assertTrue(g.lines.zipWithNext().all { (a, b) -> a.last().x < b.first().x }, "runs are in time order")
        assertEquals(3, g.ticks.size)
    }

    @Test
    fun aFlatSeriesIsDrawnThroughTheMiddleOfTheBox() {
        val g = geometry((480..540 step 5).map { minute(it, 61.0) })
        assertTrue(g.yMax > g.yMin)
        assertTrue(g.lines.single().all { kotlin.math.abs(it.y - 0.5f) < 1e-4f })
    }

    private fun steps(vararg windows: Triple<Int, Int, Long>): List<StepSample> =
        windows.map { (from, to, n) -> StepSample(dayStart.plusSeconds(from * 60L), dayStart.plusSeconds(to * 60L), n, false) }

    @Test
    fun stepsAreSummedIntoTheHourTheyStartedInAndAnEmptyHourHasNoBar() {
        val bars = HourlyBars.of(steps(Triple(490, 500, 300), Triple(520, 530, 200), Triple(605, 615, 150)), dayStart, 24)
        assertEquals(listOf(8, 10), bars.bars.map { it.hour }, "hour 9 had none")
        assertEquals(listOf(500L, 150L), bars.bars.map { it.steps })
        assertEquals(500L, bars.busiest)
        assertEquals(1.0f, bars.bars[0].height, 1e-6f)
        assertEquals(0.3f, bars.bars[1].height, 1e-6f)
        assertEquals(8 / 24f, bars.bars[0].x, 1e-6f)
        assertEquals(1 / 24f, bars.bars[0].width, 1e-6f)
    }

    @Test
    fun noStepsDrawNoBarsAndAnOutOfDayWindowIsLeftOut() {
        assertEquals(emptyList(), HourlyBars.of(emptyList(), dayStart, 24).bars)
        // A window that started before the day and one that starts after it are not this day's.
        val outside = listOf(
            StepSample(dayStart.minusSeconds(3_600), dayStart.minusSeconds(60), 90, false),
            StepSample(span.end.plusSeconds(60), span.end.plusSeconds(600), 40, false),
        )
        assertEquals(emptyList(), HourlyBars.of(outside, dayStart, 24).bars)
    }
}
