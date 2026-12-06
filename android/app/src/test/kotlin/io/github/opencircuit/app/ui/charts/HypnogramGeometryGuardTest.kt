package io.github.opencircuit.app.ui.charts

import io.github.opencircuit.app.ui.charts.HypnogramGeometry.Row
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the Kotlin port of the hypnogram helpers adds beyond upstream's tests: nothing to read on an
 * empty night, a touch that lands beside a block or on one too narrow to hit, the reach of that touch
 * for a chart of a given width, a zone and digits that follow the caller and not the phone, rounding as
 * Swift's `rounded()`, the five-minute edge of a step line, and the check that the port holds every
 * upstream test under its name. Every time is synthetic.
 */
class HypnogramGeometryGuardTest {

    private val saved = Locale.getDefault()

    @AfterTest
    fun restoreLocale() = Locale.setDefault(saved)

    private val t0: Instant = Instant.ofEpochSecond(1_790_000_000) // 2026-09-21 00:53:20 UTC
    private fun at(minutes: Double): Instant = t0.plusMillis((minutes * 60_000).toLong())
    private fun seg(from: Double, to: Double, stage: SleepStage) = SleepSegment(at(from), at(to), stage)
    private fun minutes(m: Long): Duration = Duration.ofMinutes(m)

    @Test
    fun anEmptyNightHasNothingToReadOrJoin() {
        val none = HypnogramGeometry.plotted(emptyList())
        assertEquals(emptyList(), none)
        assertNull(HypnogramGeometry.segment(at(0.0), none))
        assertNull(HypnogramGeometry.segmentNear(at(0.0), none, minutes(30)))
        assertNull(HypnogramGeometry.nextSelection(at(0.0), null, none))
        assertEquals(emptyList(), HypnogramGeometry.transitions(none))
        assertEquals(Duration.ZERO, HypnogramGeometry.slopFor(none, 360f))
    }

    @Test
    fun everyStageHasItsRowAndOnlyInBedHasNone() {
        assertEquals(
            listOf(Row.AWAKE, Row.REM, Row.LIGHT, Row.DEEP, null),
            listOf(SleepStage.AWAKE, SleepStage.ASLEEP_REM, SleepStage.ASLEEP_CORE, SleepStage.ASLEEP_DEEP, SleepStage.IN_BED).map(HypnogramGeometry::row),
        )
        assertEquals(listOf("Awake", "REM", "Light", "Deep"), Row.entries.map { it.label }, "Awake on top, Deep at the bottom")
    }

    @Test
    fun aBackwardsSegmentIsNotDrawn() {
        assertEquals(emptyList(), HypnogramGeometry.plotted(listOf(seg(30.0, 10.0, SleepStage.ASLEEP_CORE))))
    }

    @Test
    fun segmentsStartingTogetherKeepTheOrderGivenAndTheLaterOneWinsATouch() {
        val a = seg(0.0, 30.0, SleepStage.ASLEEP_CORE)
        val b = seg(0.0, 20.0, SleepStage.AWAKE)
        val plotted = HypnogramGeometry.plotted(listOf(a, b))
        assertEquals(listOf(a, b), plotted)
        assertEquals(b, HypnogramGeometry.segment(at(10.0), plotted), "overlap: the later one is read")
        assertEquals(a, HypnogramGeometry.segment(at(25.0), plotted))
    }

    @Test
    fun aTouchBesideABlockPicksItWithinTheSlopAndNothingBeyondIt() {
        val plotted = HypnogramGeometry.plotted(listOf(seg(100.0, 101.0, SleepStage.AWAKE))) // a one-minute block
        val slop = minutes(3)
        assertEquals(plotted[0], HypnogramGeometry.segmentNear(at(98.0), plotted, slop), "2 min before the block")
        assertEquals(plotted[0], HypnogramGeometry.segmentNear(at(98.0), plotted, minutes(2)), "exactly at the reach")
        assertNull(HypnogramGeometry.segmentNear(at(97.9), plotted, minutes(2)), "just past the reach")
        assertEquals(plotted[0], HypnogramGeometry.segmentNear(at(103.5), plotted, slop), "2.5 min after the block")
        assertNull(HypnogramGeometry.segmentNear(at(98.0), plotted, Duration.ZERO), "no slop is the exact rule")
        assertNull(HypnogramGeometry.segmentNear(at(98.0), plotted, Duration.ofMinutes(-3)), "a negative slop is no slop")
    }

    @Test
    fun betweenTwoBlocksTheNearerOneIsPickedAndAnEqualDistancePicksTheEarlier() {
        val plotted = HypnogramGeometry.plotted(listOf(seg(0.0, 10.0, SleepStage.ASLEEP_CORE), seg(20.0, 30.0, SleepStage.ASLEEP_DEEP)))
        assertEquals(plotted[0], HypnogramGeometry.segmentNear(at(13.0), plotted, minutes(8)))
        assertEquals(plotted[1], HypnogramGeometry.segmentNear(at(17.0), plotted, minutes(8)))
        assertEquals(plotted[0], HypnogramGeometry.segmentNear(at(15.0), plotted, minutes(8)), "5 min from each")
    }

    @Test
    fun aTapBesideAPickedBlockClearsItAgainAndAZeroSlopTapInTheGapPicksNothing() {
        val plotted = HypnogramGeometry.plotted(listOf(seg(0.0, 10.0, SleepStage.ASLEEP_CORE), seg(60.0, 70.0, SleepStage.ASLEEP_DEEP)))
        val slop = minutes(5)
        val first = HypnogramGeometry.nextSelection(at(12.0), null, plotted, slop)
        assertEquals(at(12.0), first, "a tap 2 min past the first block picks it")
        assertNull(HypnogramGeometry.nextSelection(at(13.0), first, plotted, slop), "another tap near the same block clears it")
        assertEquals(at(58.0), HypnogramGeometry.nextSelection(at(58.0), first, plotted, slop), "a tap near the other block moves the pick")
        assertNull(HypnogramGeometry.nextSelection(at(12.0), null, plotted), "without a slop the same tap picks nothing")
    }

    @Test
    fun theReachOfATouchIsTwentyFourDpOfTheNightsSpan() {
        // An 8-hour night on a chart 360 dp wide: 24 dp is 1/15 of it, 32 minutes.
        val plotted = HypnogramGeometry.plotted(listOf(seg(0.0, 240.0, SleepStage.ASLEEP_CORE), seg(240.0, 480.0, SleepStage.ASLEEP_DEEP)))
        assertEquals(minutes(32), HypnogramGeometry.slopFor(plotted, 360f))
        assertEquals(minutes(64), HypnogramGeometry.slopFor(plotted, 180f), "a narrower chart reaches further in time")
        assertEquals(Duration.ZERO, HypnogramGeometry.slopFor(plotted, 0f))
        assertEquals(Duration.ZERO, HypnogramGeometry.slopFor(plotted, Float.NaN))
        assertEquals(Duration.ZERO, HypnogramGeometry.slopFor(plotted, 360f, slopDp = 0f))
        assertEquals(24f, HypnogramGeometry.TAP_SLOP_DP)
    }

    @Test
    fun aGapOfExactlyFiveMinutesIsJoinedAndOneNanosecondMoreIsNot() {
        val a = SleepSegment(at(0.0), at(10.0), SleepStage.ASLEEP_CORE)
        val joined = SleepSegment(at(15.0), at(20.0), SleepStage.ASLEEP_DEEP)
        val apart = SleepSegment(at(15.0).plusNanos(1), at(20.0), SleepStage.ASLEEP_DEEP)
        assertEquals(1, HypnogramGeometry.transitions(listOf(a, joined)).size)
        assertEquals(0, HypnogramGeometry.transitions(listOf(a, apart)).size)
    }

    @Test
    fun segmentsThatOverlapStillJoinAndTheLineSitsAtTheLaterStart() {
        val steps = HypnogramGeometry.transitions(listOf(seg(0.0, 12.0, SleepStage.ASLEEP_CORE), seg(10.0, 20.0, SleepStage.AWAKE)))
        assertEquals(listOf(HypnogramGeometry.Transition(at(10.0), Row.LIGHT, Row.AWAKE)), steps)
    }

    @Test
    fun theSpanTimesAreInTheZoneGivenAsAsciiWhateverThePhoneIsSetTo() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val s = SleepSegment(Instant.parse("2026-09-21T01:14:00Z"), Instant.parse("2026-09-21T01:51:00Z"), SleepStage.ASLEEP_REM)
        assertEquals("01:14 – 01:51 · 37m", HypnogramGeometry.span(s, ZoneOffset.UTC))
        assertEquals("11:14 – 11:51 · 37m", HypnogramGeometry.span(s, ZoneOffset.ofHours(10)))
    }

    @Test
    fun theSpanRoundsTheMinutesHalfAwayFromZeroAndGivesHoursPastSixtyAfterRounding() {
        fun lengthOf(seconds: Long) = HypnogramGeometry.span(SleepSegment(t0, t0.plusSeconds(seconds), SleepStage.AWAKE), ZoneOffset.UTC).substringAfter("· ")
        assertEquals("0m", lengthOf(29))
        assertEquals("1m", lengthOf(30), "half a minute rounds up, as Swift's rounded()")
        assertEquals("59m", lengthOf(3_569))
        assertEquals("1h 0m", lengthOf(3_570), "59.5 minutes is an hour")
        assertEquals("0m", lengthOf(0))
    }

    /**
     * The port holds every upstream test once, under its upstream name. The list is the `func test`
     * lines of ios/OpenCircuitTests/SleepHypnogramChartTests.swift @ 2d07e550, in file order; the Kotlin
     * side is read off the compiled test class, not typed.
     */
    @Test
    fun thePortHoldsEveryUpstreamHypnogramTestOnce() {
        val upstream = listOf(
            "testPlottedDropsInBedAndEmptySegmentsAndSortsByTime", "testATouchReadsTheSegmentUnderItAndABoundaryBelongsToTheNextOne",
            "testStepLinesJoinOnlyTouchingSegmentsOfDifferentStages", "testTheReadoutSpanGivesHoursOnlyPastAnHour",
            "testATapPicksABlockATapOnItAgainOrOnNothingClears",
        )
        assertEquals(5, upstream.size)
        val expected = upstream.map { it.removePrefix("test").replaceFirstChar(Char::lowercaseChar) }.sorted()
        val ported = HypnogramGeometryTest::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.sorted()
        assertEquals(expected, ported)
    }

    @Test
    fun theHelpersReadNoAmbientClockZoneOrLocale() {
        val source = java.io.File("src/main/kotlin/io/github/opencircuit/app/ui/charts/HypnogramGeometry.kt")
        assertTrue(source.isFile)
        val ambient = Regex("""\b[A-Z]\w*\.now\(|systemDefault\(|Locale\.getDefault\(|currentTimeMillis\(|String\.format\("%""")
        assertEquals(emptyList(), source.readLines().filter { ambient.containsMatchIn(it) })
    }
}
