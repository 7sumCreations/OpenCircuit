package io.github.opencircuit.app.today

import io.github.opencircuit.app.ui.charts.ChartPoint
import io.github.opencircuit.app.ui.charts.TrendGeometry
import io.github.opencircuit.app.ui.charts.TrendLegend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The trend chart's geometry, as points and rectangles in a unit box (x 0 → 1 left to right, y 0
 * at the top): the draw call only scales it. A missing day breaks the solid line and is bridged by a
 * dashed one only between two days with data; every day with data is an outlined dot; a day alone between
 * gaps is a dot; the newest day is the larger dot; the usual-range band is a rectangle, none while
 * the baseline is learning; the y domain is the data and the band padded by 30 % of their span.
 */
class TrendGeometryTest {

    private val padding = 0.30

    private fun close(expected: Double, actual: Float, what: String) = assertEquals(expected, actual.toDouble(), 1e-6, what)

    @Test
    fun aMissingDayBetweenTwoDaysWithDataStillBreaksTheSolidLineButIsBridgedByADashedOne() {
        // Changed on purpose: a missing day used to leave a bare hole in the line. The solid line still
        // breaks there, and a dashed bridge now joins the two days with data on either side of it.
        val g = TrendGeometry.of(listOf(50.0, 52.0, null, 51.0, null, 49.0, 50.0), band = null)
        assertEquals(listOf(listOf(0, 1), listOf(5, 6)), g.segments.map { seg -> seg.map { Math.round(it.x * 6) } })
        assertEquals(1, g.dots.size, "day 3 stands alone")
        close(3.0 / 6, g.dots.single().x, "the dot sits at its day")
        val newest = g.newest!!
        close(1.0, newest.x, "the newest day is the last slot")
        assertTrue(g.segments.last().last() == newest, "the newest point also ends its segment")
        assertEquals(listOf(1 to 3, 3 to 5), g.bridges.map { Math.round(it.from.x * 6) to Math.round(it.to.x * 6) }, "one dashed bridge across each missing stretch")
    }

    @Test
    fun aBridgeJoinsTheNearestDaysWithDataAcrossALongGapAtTheirOwnHeights() {
        val g = TrendGeometry.of(listOf(40.0, null, null, null, 60.0), band = null)
        val bridge = g.bridges.single()
        close(0.0, bridge.from.x, "starts on the first day")
        close(1.0, bridge.to.x, "ends on the last day")
        assertTrue(bridge.from.y > bridge.to.y, "40 sits lower than 60 (y grows downward)")
    }

    @Test
    fun noBridgeBeforeTheFirstDayWithDataOrAfterTheLastOne() {
        val g = TrendGeometry.of(listOf(null, null, 50.0, 51.0, null, null), band = null)
        assertEquals(emptyList(), g.bridges, "empty days at either end are never bridged")
        assertEquals(1, g.segments.size)
        assertNull(g.newest, "the last slot has no value, so there is no latest dot")
    }

    @Test
    fun daysThatTouchNeedNoBridgeAndALoneDayHasNone() {
        assertEquals(emptyList(), TrendGeometry.of(listOf(50.0, 51.0, 52.0), band = null).bridges)
        assertEquals(emptyList(), TrendGeometry.of(listOf(null, 50.0, null), band = null).bridges, "one day with data has nothing to bridge to")
        assertEquals(emptyList(), TrendGeometry.of(listOf(null, null), band = null).bridges)
    }

    @Test
    fun everyDayWithDataGetsAnOutlinedDotExceptTheLatestWhichIsTheFilledOne() {
        val g = TrendGeometry.of(listOf(50.0, null, 52.0, 51.0, 53.0), band = null)
        assertEquals(listOf(0, 2, 3), g.dayDots.map { Math.round(it.x * 4) }, "one per day with data, the latest left out")
        close(1.0, g.newest!!.x, "the latest is the filled dot")
        // The latest day when it has no value: every day with data keeps its outlined dot.
        val noLatest = TrendGeometry.of(listOf(50.0, 52.0, null), band = null)
        assertEquals(listOf(0, 1), noLatest.dayDots.map { Math.round(it.x * 2) })
        assertNull(noLatest.newest)
    }

    @Test
    fun theLegendNamesTheThreeMarksInWords() {
        assertEquals(
            listOf(TrendLegend.Mark.BRIDGE, TrendLegend.Mark.DAY, TrendLegend.Mark.LATEST),
            TrendLegend.items.map { it.first },
        )
        assertEquals(
            listOf("Dashed line: no reading between two days that have one", "Outlined dot: a day with a reading", "Filled dot: the latest day"),
            TrendLegend.items.map { it.second },
        )
    }

    @Test
    fun theYDomainIsTheDataAndBandPaddedByThirtyPercentOfTheSpan() {
        val g = TrendGeometry.of(listOf(40.0, 60.0), band = 45.0..65.0)
        val span = 65.0 - 40.0
        assertEquals(40.0 - span * padding / 2, g.yMin, 1e-9)
        assertEquals(65.0 + span * padding / 2, g.yMax, 1e-9)
        // y is inverted: the top of the box is the domain's top.
        close((g.yMax - 60.0) / (g.yMax - g.yMin), g.newest!!.y, "60 maps under the top padding")
        val band = g.band!!
        close((g.yMax - 65.0) / (g.yMax - g.yMin), band.top, "band top at 65")
        close((g.yMax - 45.0) / (g.yMax - g.yMin), band.bottom, "band bottom at 45")
        assertTrue(band.top < band.bottom)
    }

    @Test
    fun noBandWhileTheBaselineIsLearning() {
        assertNull(TrendGeometry.of(listOf(50.0, 52.0, 58.0), band = null).band)
    }

    @Test
    fun aFlatSeriesStillHasHeightAndSitsMidBox() {
        val g = TrendGeometry.of(listOf(50.0, 50.0, 50.0), band = null)
        assertTrue(g.yMax > g.yMin)
        close(0.5, g.newest!!.y, "a flat line is drawn through the middle")
    }

    @Test
    fun anEmptySeriesDrawsNothing() {
        val g = TrendGeometry.of(listOf(null, null, null), band = null)
        assertEquals(emptyList(), g.segments)
        assertEquals(emptyList(), g.dots)
        assertNull(g.newest)
        assertNull(g.band)
    }

    @Test
    fun noNewestDotWhenTheLastDayHasNoValue() {
        // Steps: today's partial total is never plotted, so yesterday ends the line and no accent dot is drawn.
        val g = TrendGeometry.of(listOf(8_000.0, 9_000.0, 12_000.0, null), band = null)
        assertNull(g.newest)
        assertEquals(1, g.segments.size)
    }

    @Test
    fun aSingleDayWindowStillPlacesItsPoint() {
        val g = TrendGeometry.of(listOf(42.0), band = null)
        assertEquals(ChartPoint(0.5f, 0.5f), g.newest)
    }

    @Test
    fun ticksAreThreeEvenValuesInsideTheDomainWithTheirHeights() {
        val g = TrendGeometry.of(listOf(40.0, 60.0), band = null)
        assertEquals(3, g.ticks.size)
        assertTrue(g.ticks.all { it.value in g.yMin..g.yMax })
        for (t in g.ticks) close((g.yMax - t.value) / (g.yMax - g.yMin), t.y, "tick ${t.value}")
    }

    @Test
    fun theDescriptionSaysTheRangeAndTheUsualBandInWords() {
        val text = TrendGeometry.describe("HRV", listOf(50.0, null, 58.0), "milliseconds", 47.0..53.0) { it.toInt().toString() }
        assertEquals("HRV over the last 3 days, 2 days with data, ranging from 50 to 58 milliseconds. Usual range 47 to 53", text)
        assertEquals("HRV chart, no data in the last 3 days", TrendGeometry.describe("HRV", listOf(null, null, null), "milliseconds", null) { it.toString() })
    }
}
