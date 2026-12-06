package io.github.opencircuit.app.today

import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tile's trend screen, as upstream's `MetricDetailView` (ios/OpenCircuit/Dashboard/
 * MetricDetailView.swift @ 2d07e550) builds it: the tile rebuilt over a 14- or 30-day window
 * ending on the day shown, the usual band and its mean, the day shown as the emphasised last
 * point, MIN / AVG / MAX over the window's days, "N of M days", what the number is, and the same
 * rows as a table and as the chart's read-out. Measure only on heart rate and SpO₂.
 */
class TileDetailPresenterTest {

    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val today: LocalDate = LocalDate.of(2026, 10, 21)
    private val now: Instant = today.atStartOfDay(zone).plusHours(18).toInstant()

    private fun at(day: LocalDate, hour: Int): Instant = day.atStartOfDay(zone).plusHours(hour.toLong()).toInstant()

    /** Daytime heart rate on 20 of the last 30 days (none on days 3–12 back): 60 + (back % 5) bpm. */
    private fun trends(): TodayTrends {
        val hr = (0 until 30).filter { it !in 3..12 }.flatMap { back ->
            val d = today.minusDays(back.toLong())
            (9..17).map { h -> QuantitySample(kind = MetricKind.HEART_RATE, start = at(d, h), value = 60.0 + back % 5) }
        }
        return TodayTrends.of(TodayWindowInputs(hr = hr), zone)
    }

    @Test
    fun fourteenDaysEndingTodayWithBandMeanStatsAndCount() {
        val ui = TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 14, today, now, zone)
        assertEquals("Heart rate", ui.title)
        assertEquals("Ending today", ui.subtitle)
        assertEquals(14, ui.rows.size)
        assertEquals(today.minusDays(13), ui.rows.first().day)
        assertEquals(today, ui.rows.last().day)
        // Days 0–2 and 13 back have readings: 60, 61, 62 and 63.
        assertEquals("4 of 14 days", ui.count)
        assertEquals(listOf("MIN" to "60", "AVG" to "62", "MAX" to "63"), ui.stats.map { it.label to it.value })
        assertEquals("60", ui.value)
        assertEquals("Wed 21 Oct: 60 bpm", ui.rows.last().readout)
        assertEquals("Fri 16 Oct: no reading", ui.rows[8].readout)
        assertNotNull(ui.chart.newest, "the day shown is the emphasised last point")
        assertEquals(DetailMeasure.HEART_RATE, ui.measure)
        assertEquals(TodayTiles.what(TodayTile.Metric.HEART_RATE), ui.about)
        // Every third day back from the last: the 9th, 12th, 15th, 18th and today.
        assertEquals(listOf("9", "12", "15", "18", "Today"), ui.xLabels.map { it.text })
        assertEquals(1f, ui.xLabels.last().x)
    }

    @Test
    fun thirtyDaysWidenTheWindowAndItsCounts() {
        val ui = TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 30, today, now, zone)
        assertEquals(30, ui.rows.size)
        assertEquals("20 of 30 days", ui.count)
        val band = assertNotNull(ui.chart.band, "20 days of baseline: a usual range")
        val mean = assertNotNull(ui.chart.mean, "the dashed mean rule")
        assertTrue(mean in band.top..band.bottom, "the mean sits inside the band: $mean in $band")
        assertTrue(ui.usual.startsWith("Usual "), ui.usual)
        // Every seventh day back from the last.
        assertEquals(listOf("23", "30", "7", "14", "Today"), ui.xLabels.map { it.text })
    }

    @Test
    fun aPastDayEndsTheWindowOnItAndAMetricWithoutDataSaysSo() {
        val shown = today.minusDays(14)
        val ui = TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 14, shown, now, zone)
        assertEquals("Ending Wed 7 Oct", ui.subtitle)
        assertEquals(shown, ui.rows.last().day)
        assertEquals("64", ui.value, "that day's own value: 60 + 14 % 5")

        val spo2 = TileDetailPresenter.present(trends(), TodayTile.Metric.SPO2, 14, today, now, zone)
        assertNull(spo2.value)
        assertEquals("0 of 14 days", spo2.count)
        assertEquals(emptyList(), spo2.stats, "no MIN / AVG / MAX over nothing")
        assertEquals(DetailMeasure.SPO2, spo2.measure)
        assertTrue(spo2.description.startsWith("SpO₂ chart, no data in the last 14 days"), spo2.description)
        assertNull(TileDetailPresenter.present(trends(), TodayTile.Metric.HRV, 14, today, now, zone).measure)
    }

    @Test
    fun todaysStepsDetailReadsTodaysRunningTotalNotNoReading() {
        val steps = (0 until 14).map { back ->
            val d = today.minusDays(back.toLong())
            io.github.opencircuit.store.DailySteps(d.atStartOfDay(zone).toInstant(), if (back == 0) 8_432 else 11_000L + back * 100, now)
        }
        val ui = TileDetailPresenter.present(TodayTrends.of(TodayWindowInputs(dailies = steps), zone), TodayTile.Metric.STEPS, 14, today, now, zone)
        assertEquals("8,432", ui.value)
        // The chart keeps complete days only (a growing total would plot as a cliff); its words do not deny today's steps.
        assertEquals("Wed 21 Oct: 8,432 so far", ui.rows.last().readout)
        assertEquals("8,432", ui.rows.last().value)
        assertTrue(ui.description.endsWith("Wednesday 21 October: 8,432 steps so far."), ui.description)
        // Tick labels in the tile's own format: grouped thousands.
        assertTrue(ui.tickLabels.all { (_, text) -> text.contains(",") }, ui.tickLabels.toString())
    }

    @Test
    fun tickLabelsUseTheTilesOwnNumberFormat() {
        val ui = TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 30, today, now, zone)
        assertEquals(ui.chart.ticks.map { it.y to TileNumber.WHOLE.format(it.value) }, ui.tickLabels)
    }

    // ---- the 1 day range -------------------------------------------------------------------

    /** A reading every five minutes through [day] (288), `60 + (index % 7)` bpm: 60 to 66, mean 62.99. */
    private fun fiveMinuteHeartRate(day: LocalDate, base: Double = 60.0): List<QuantitySample> =
        (0 until 288).map { QuantitySample(kind = MetricKind.HEART_RATE, start = day.atStartOfDay(zone).toInstant().plusSeconds(it * 300L), value = base + it % 7) }

    private fun oneDay(inputs: TodayWindowInputs, metric: TodayTile.Metric, day: LocalDate = today): TileDetailUi =
        TileDetailPresenter.present(TodayTrends.of(inputs, zone, day), metric, 1, day, now, zone)

    @Test
    fun oneDayOfHeartRateIsATimelineOfThatDaysReadingsWithTheirOwnMinAvgMax() {
        // Yesterday's higher readings must not leak into today's figures.
        val ui = oneDay(TodayWindowInputs(hr = fiveMinuteHeartRate(today.minusDays(1), base = 100.0) + fiveMinuteHeartRate(today)), TodayTile.Metric.HEART_RATE)
        assertEquals(1, ui.days)
        val timeline = assertIs<IntradayUi.Timeline>(ui.intraday)
        assertEquals(1, timeline.geometry.lines.size)
        assertEquals(listOf("MIN" to "60", "AVG" to "63", "MAX" to "66"), ui.stats.map { it.label to it.value })
        assertEquals("288 readings", ui.count)
        assertEquals(1, ui.rows.size)
        assertEquals(today, ui.rows.single().day)
        assertEquals("Heart rate on Wednesday 21 October, 288 readings, from 60 to 66 beats per minute.", ui.description)
        assertEquals(listOf("00:00", "06:00", "12:00", "18:00", "24:00"), timeline.xLabels.map { it.text })
        assertNull(ui.note, "heart rate has no sentence of its own")
    }

    @Test
    fun theOneDayViewIsOnlyAskedForOneDayAndTheOtherRangesCarryNoIntraday() {
        assertNull(TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 14, today, now, zone).intraday)
        assertNull(TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 30, today, now, zone).intraday)
        assertEquals(listOf(1, 14, 30), TileDetailPresenter.RANGES)
        assertFailsWith<IllegalArgumentException> { TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 7, today, now, zone) }
    }

    @Test
    fun oneLoneReadingForTheDayIsADotAndSaysOneReading() {
        val lone = listOf(QuantitySample(kind = MetricKind.HEART_RATE, start = at(today, 9), value = 71.0))
        val ui = oneDay(TodayWindowInputs(hr = lone), TodayTile.Metric.HEART_RATE)
        val timeline = assertIs<IntradayUi.Timeline>(ui.intraday)
        assertEquals(emptyList(), timeline.geometry.lines)
        assertEquals(1, timeline.geometry.dots.size)
        assertEquals("1 reading", ui.count)
        assertEquals("Heart rate on Wednesday 21 October, 1 reading, 71 beats per minute.", ui.description)
    }

    @Test
    fun aDayWithNoReadingsIsAnEmptyTimelineThatSaysSo() {
        val ui = oneDay(TodayWindowInputs(hr = fiveMinuteHeartRate(today.minusDays(1))), TodayTile.Metric.HEART_RATE)
        val timeline = assertIs<IntradayUi.Timeline>(ui.intraday)
        assertEquals(emptyList(), timeline.geometry.lines)
        assertEquals(emptyList(), timeline.geometry.dots)
        assertEquals(emptyList(), ui.stats)
        assertEquals("0 readings", ui.count)
        assertEquals("Heart rate chart, no readings on Wednesday 21 October", ui.description)
    }

    @Test
    fun theOtherVitalsAreTimelinesInTheirOwnUnits() {
        val at10 = at(today, 10)
        val inputs = TodayWindowInputs(
            hrv = listOf(MetricKind.HRV_SDNN).flatMap { k -> (0..6).map { QuantitySample(kind = k, start = at10.plusSeconds(it * 300L), value = 40.0 + it) } },
            spo2 = (0..6).map { QuantitySample(kind = MetricKind.SPO2, start = at10.plusSeconds(it * 300L), value = 0.95 + it * 0.001) },
            rr = (0..6).map { QuantitySample(kind = MetricKind.RESPIRATORY_RATE, start = at10.plusSeconds(it * 300L), value = 14.0 + it * 0.1) },
            dayTemps = (0..6).map { io.github.opencircuit.store.DaytimeTemperature(at10.plusSeconds(it * 420L), 33.0 + it * 0.1) },
        )
        // SpO2 is stored as a fraction and shown as a percent.
        assertEquals(listOf("95", "95", "96"), oneDay(inputs, TodayTile.Metric.SPO2).stats.map { it.value })
        assertEquals(listOf("40", "43", "46"), oneDay(inputs, TodayTile.Metric.HRV).stats.map { it.value })
        assertEquals(listOf("14.0", "14.3", "14.6"), oneDay(inputs, TodayTile.Metric.RESPIRATORY_RATE).stats.map { it.value })
        assertEquals(listOf("33.0", "33.3", "33.6"), oneDay(inputs, TodayTile.Metric.SKIN_TEMP).stats.map { it.value })
        for (m in listOf(TodayTile.Metric.SPO2, TodayTile.Metric.HRV, TodayTile.Metric.RESPIRATORY_RATE, TodayTile.Metric.SKIN_TEMP)) {
            assertIs<IntradayUi.Timeline>(oneDay(inputs, m).intraday, "$m")
        }
    }

    @Test
    fun restingHeartRateOnOneDayShowsTheDaysHeartRateAndSaysSo() {
        val ui = oneDay(TodayWindowInputs(hr = fiveMinuteHeartRate(today)), TodayTile.Metric.RESTING_HR)
        val timeline = assertIs<IntradayUi.Timeline>(ui.intraday)
        assertEquals(1, timeline.geometry.lines.size, "the day's heart rate is drawn")
        assertEquals("Resting heart rate is one figure for the whole day, so this shows the day's heart rate instead.", ui.note)
        assertNull(TileDetailPresenter.present(trends(), TodayTile.Metric.RESTING_HR, 14, today, now, zone).note, "14 days is the daily figure itself")
    }

    @Test
    fun oneDayOfStepsIsHourlyBarsAndTheConnectedTimeSentenceShowsOnEveryRange() {
        val sentence = "Counts steps only while the ring is connected to this phone."
        val deltas = listOf(
            io.github.opencircuit.store.StepSample(at(today, 8), at(today, 8).plusSeconds(600), 400, false),
            io.github.opencircuit.store.StepSample(at(today, 10), at(today, 10).plusSeconds(600), 100, false),
        )
        val inputs = TodayWindowInputs(stepDeltas = deltas)
        val one = oneDay(inputs, TodayTile.Metric.STEPS)
        val bars = assertIs<IntradayUi.Bars>(one.intraday)
        assertEquals(listOf(8, 10), bars.bars.bars.map { it.hour })
        assertEquals(sentence, one.note)
        assertEquals(sentence, TileDetailPresenter.present(TodayTrends.of(inputs, zone, today), TodayTile.Metric.STEPS, 14, today, now, zone).note)
        assertEquals(sentence, TileDetailPresenter.present(TodayTrends.of(inputs, zone, today), TodayTile.Metric.STEPS, 30, today, now, zone).note)
        // Heart rate carries no such sentence on any range.
        for (days in listOf(14, 30)) assertNull(TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, days, today, now, zone).note)
    }

    @Test
    fun oneDayOfSleepIsTheNightsStageTimelineAndEmptyWhenNoneWasRecorded() {
        val bed = at(today.minusDays(1), 23)
        val wake = at(today, 7)
        val hypnogram = listOf(
            SleepSegment(bed, bed.plusSeconds(3_600), SleepStage.ASLEEP_CORE),
            SleepSegment(bed.plusSeconds(3_600), wake, SleepStage.ASLEEP_DEEP),
        )
        fun night(h: List<SleepSegment>) = TodayNight(today.atStartOfDay(zone).toInstant(), 420, 80, 30, 33.0, bed, wake, h)
        val withStages = oneDay(TodayWindowInputs(nights = listOf(night(hypnogram))), TodayTile.Metric.SLEEP)
        assertEquals(hypnogram, assertIs<IntradayUi.Night>(withStages.intraday).segments)
        val without = oneDay(TodayWindowInputs(nights = listOf(night(emptyList()))), TodayTile.Metric.SLEEP)
        assertEquals(emptyList(), assertIs<IntradayUi.Night>(without.intraday).segments)
        val noNight = oneDay(TodayWindowInputs(), TodayTile.Metric.SLEEP)
        assertEquals(emptyList(), assertIs<IntradayUi.Night>(noNight.intraday).segments)
    }

    @Test
    fun theChartIsDescribedInWordsWithItsLastDay() {
        val ui = TileDetailPresenter.present(trends(), TodayTile.Metric.HEART_RATE, 14, today, now, zone)
        assertTrue(ui.description.startsWith("Heart rate over the last 14 days, 4 days with data, ranging from 60 to 63 beats per minute"), ui.description)
        assertTrue(ui.description.endsWith("Wednesday 21 October: 60 beats per minute."), ui.description)
    }
}
