package io.github.opencircuit.app.ui.charts

import io.github.opencircuit.app.ui.charts.HypnogramGeometry.Row
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared hypnogram's pure helpers: which segment a touch reads out, and where the step lines go.
 * Every time is synthetic.
 *
 * Port of upstream ios/OpenCircuitTests/SleepHypnogramChartTests.swift (@ 2d07e550, the last MIT
 * commit to touch it): all 5 tests, each under its upstream name, the `// :n` line citing it. Kotlin-only
 * checks are in [HypnogramGeometryGuardTest].
 */
class HypnogramGeometryTest {

    private val t0: Instant = Instant.ofEpochSecond(1_790_000_000)
    private fun at(minutes: Double): Instant = t0.plusMillis((minutes * 60_000).toLong())
    private fun seg(from: Double, to: Double, stage: SleepStage) = SleepSegment(at(from), at(to), stage)

    // :16
    @Test
    fun plottedDropsInBedAndEmptySegmentsAndSortsByTime() {
        val plotted = HypnogramGeometry.plotted(
            listOf(seg(30.0, 60.0, SleepStage.ASLEEP_DEEP), seg(0.0, 90.0, SleepStage.IN_BED), seg(0.0, 30.0, SleepStage.ASLEEP_CORE), seg(60.0, 60.0, SleepStage.AWAKE)),
        )
        assertEquals(listOf(SleepStage.ASLEEP_CORE, SleepStage.ASLEEP_DEEP), plotted.map { it.stage })
    }

    // :23
    @Test
    fun aTouchReadsTheSegmentUnderItAndABoundaryBelongsToTheNextOne() {
        val plotted = HypnogramGeometry.plotted(listOf(seg(0.0, 30.0, SleepStage.ASLEEP_CORE), seg(30.0, 50.0, SleepStage.ASLEEP_REM)))
        assertEquals(SleepStage.ASLEEP_CORE, HypnogramGeometry.segment(at(10.0), plotted)?.stage)
        assertEquals(SleepStage.ASLEEP_REM, HypnogramGeometry.segment(at(30.0), plotted)?.stage)
        assertNull(HypnogramGeometry.segment(at(50.0), plotted), "past the night: nothing")
        assertNull(HypnogramGeometry.segment(at(-1.0), plotted), "before the night: nothing")
    }

    // :31
    @Test
    fun stepLinesJoinOnlyTouchingSegmentsOfDifferentStages() {
        val plotted = HypnogramGeometry.plotted(
            listOf(
                seg(0.0, 30.0, SleepStage.ASLEEP_CORE), seg(30.0, 40.0, SleepStage.ASLEEP_CORE), // same stage: no line
                seg(42.0, 60.0, SleepStage.ASLEEP_DEEP), // 2 min apart: joined
                seg(120.0, 150.0, SleepStage.AWAKE), // an hour apart: not joined
            ),
        )
        val steps = HypnogramGeometry.transitions(plotted)
        assertEquals(1, steps.size)
        assertEquals(at(42.0), steps.first().time)
        assertEquals(Row.LIGHT, steps.first().from)
        assertEquals(Row.DEEP, steps.first().to)
    }

    // :44
    @Test
    fun theReadoutSpanGivesHoursOnlyPastAnHour() {
        assertTrue(HypnogramGeometry.span(seg(0.0, 37.0, SleepStage.ASLEEP_REM), ZoneOffset.UTC).endsWith("· 37m"))
        assertTrue(HypnogramGeometry.span(seg(0.0, 95.0, SleepStage.ASLEEP_CORE), ZoneOffset.UTC).endsWith("· 1h 35m"))
    }

    // :49
    @Test
    fun aTapPicksABlockATapOnItAgainOrOnNothingClears() {
        val plotted = HypnogramGeometry.plotted(listOf(seg(0.0, 30.0, SleepStage.ASLEEP_CORE), seg(30.0, 50.0, SleepStage.ASLEEP_REM)))
        val first = HypnogramGeometry.nextSelection(at(10.0), null, plotted)
        assertEquals(at(10.0), first, "a tap on a block picks it")
        assertEquals(at(40.0), HypnogramGeometry.nextSelection(at(40.0), first, plotted), "a tap on another block moves the pick")
        assertNull(HypnogramGeometry.nextSelection(at(20.0), first, plotted), "a second tap on the same block clears it")
        assertNull(HypnogramGeometry.nextSelection(at(90.0), first, plotted), "a tap off every block clears it")
    }
}
