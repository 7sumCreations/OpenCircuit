package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.TrendsEngine
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The eight sleep trend cards, from plain per-night values: which cards exist, what each range
 * shows (1 day: that night's value and where it sits against the usual, no line; 14 and 30 days: a
 * line with the usual band), what a night with no value does (no point, never a zero) and the words
 * each chart carries. Numbers are typed as literals so a changed rule fails here.
 */
class SleepTrendsTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val last = LocalDate.of(2026, 12, 6)

    private fun point(
        day: LocalDate,
        score: Int? = null,
        stress: Int? = null,
        minutes: Int? = null,
        skin: Double? = null,
        hr: Double? = null,
        hrv: Double? = null,
        spo2: Double? = null,
        rr: Double? = null,
    ) = TrendsEngine.DailyPoint(
        date = day.atStartOfDay(utc).toInstant(),
        sleepMinutes = minutes, sleepScore = score, stressScore = stress, skinTempC = skin,
        sleepHRAvg = hr, sleepHRVAvg = hrv, sleepSpO2Avg = spo2, sleepRRAvg = rr,
    )

    /** [count] nights ending on [last], each built by [night] from how many days back it is. */
    private fun nights(count: Int, night: (LocalDate, Int) -> TrendsEngine.DailyPoint?): List<TrendsEngine.DailyPoint> =
        (count - 1 downTo 0).mapNotNull { back -> night(last.minusDays(back.toLong()), back) }

    private fun data(points: List<TrendsEngine.DailyPoint>) = SleepTrendsData(points, last)

    private fun full(back: Int, day: LocalDate, skin: Double? = 36.4) =
        point(day, score = 70, stress = 25, minutes = 400, skin = skin, hr = 54.0, hrv = 46.0, spo2 = 0.96, rr = 14.8)

    private fun card(ui: SleepTrendsUi, title: String): TrendCardUi = ui.cards.single { it.title == title }

    @Test
    fun theEightCardsComeInOrderWhenSomeNightHasASkinTemperature() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> full(b, d) }), days = 14, zone = utc)

        assertEquals(
            listOf("Sleep score", "Overnight stress", "Sleep duration", "Skin temperature", "Sleep heart rate", "Sleep HRV", "Sleep SpO₂", "Breathing rate"),
            ui.cards.map { it.title },
        )
    }

    @Test
    fun withNoSkinTemperatureOnAnyNightTheSkinCardIsNotDrawn() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> full(b, d, skin = null) }), days = 14, zone = utc)

        assertEquals(7, ui.cards.size)
        assertTrue(ui.cards.none { it.title == "Skin temperature" })
    }

    @Test
    fun aSkinTemperatureOfZeroMeansNoneAndHidesTheCardToo() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> full(b, d, skin = 0.0) }), days = 14, zone = utc)

        assertEquals(7, ui.cards.size)
    }

    @Test
    fun oneNightWithATemperatureBringsTheCardBack() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> full(b, d, skin = if (b == 9) 36.1 else null) }), days = 14, zone = utc)

        assertEquals(8, ui.cards.size)
    }

    @Test
    fun aFortnightHasOneSlotPerDayAndAMissingNightHasNoPointAndNeverAZero() {
        // Day 5 back has no night at all; day 3 back has a night without a score.
        val points = nights(14) { d, b ->
            when (b) {
                5 -> null
                3 -> point(d, score = null, minutes = 400)
                else -> point(d, score = 70, minutes = 400)
            }
        }

        val score = card(SleepTrends.present(data(points), 14, utc), "Sleep score")

        assertEquals(14, score.values.size)
        assertNull(score.values[14 - 1 - 5], "no night: no point")
        assertNull(score.values[14 - 1 - 3], "a night with no score: no point")
        assertEquals(70.0, score.values.last())
        val chart = assertNotNull(score.chart)
        // Eight nights, then the lone night between the two gaps, then three: broken at each gap, never bridged through a zero.
        assertEquals(listOf(8, 3), chart.segments.map { it.size })
        assertEquals(1, chart.dots.size)
        assertTrue(chart.segments.flatten().none { it.y.isNaN() })
    }

    @Test
    fun aMonthHasThirtySlots() {
        val score = card(SleepTrends.present(data(nights(30) { d, _ -> point(d, score = 70, minutes = 400) }), 30, utc), "Sleep score")

        assertEquals(30, score.values.size)
        assertNotNull(score.chart)
    }

    @Test
    fun oneDayShowsThatNightsValueAndNoLine() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> point(d, score = if (b == 0) 78 else 70, minutes = if (b == 0) 373 else 420) }), 1, utc)

        val score = card(ui, "Sleep score")
        assertEquals("78", score.value)
        assertNull(score.chart, "one day has no line")
        assertEquals(listOf(78.0), score.values)
        assertEquals("above your usual", score.position)
        // The duration speaks in hours and minutes.
        assertEquals("6 h 13 m", card(ui, "Sleep duration").value)
        assertEquals("below your usual", card(ui, "Sleep duration").position)
    }

    @Test
    fun oneDayReadsWithinWhenTheNightIsNearTheUsual() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> point(d, score = if (b == 0) 71 else 70) }), 1, utc)

        assertEquals("within your usual", card(ui, "Sleep score").position)
    }

    @Test
    fun oneDayReadsBelowWhenTheNightIsFarUnderTheUsual() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> point(d, score = if (b == 0) 50 else 70) }), 1, utc)

        assertEquals("below your usual", card(ui, "Sleep score").position)
    }

    @Test
    fun oneDayWithTooFewEarlierNightsSaysTheUsualIsStillBeingLearned() {
        val ui = SleepTrends.present(data(nights(3) { d, b -> point(d, score = if (b == 0) 78 else 70) }), 1, utc)

        val score = card(ui, "Sleep score")
        assertEquals("78", score.value)
        assertEquals("still learning your usual", score.position)
    }

    @Test
    fun oneDayWhereThatNightHasNoValueSaysSoAndNeverAZero() {
        // The newest night has a duration but no score; earlier nights have scores.
        val ui = SleepTrends.present(data(nights(14) { d, b -> point(d, score = if (b == 0) null else 70, minutes = 400) }), 1, utc)

        val score = card(ui, "Sleep score")
        assertNull(score.value)
        assertNull(score.position)
        assertEquals(listOf<Double?>(null), score.values)
        assertTrue(score.description.contains("no reading"), score.description)
    }

    @Test
    fun oneDayWithOnlyThatOneNightHasNoUsualToCompareTo() {
        val ui = SleepTrends.present(data(listOf(point(last, score = 78, minutes = 373))), 1, utc)

        assertEquals("78", card(ui, "Sleep score").value)
        assertEquals("still learning your usual", card(ui, "Sleep score").position)
    }

    @Test
    fun valuesCarryTheirUnitsAndTheBloodOxygenIsInPercent() {
        val ui = SleepTrends.present(data(nights(14) { d, b -> full(b, d) }), 1, utc)

        assertEquals("96", card(ui, "Sleep SpO₂").value)
        assertEquals("%", card(ui, "Sleep SpO₂").unit)
        assertEquals("14.8", card(ui, "Breathing rate").value)
        assertEquals("36.4", card(ui, "Skin temperature").value)
        assertEquals("°C", card(ui, "Skin temperature").unit)
        assertEquals("54", card(ui, "Sleep heart rate").value)
        assertEquals("bpm", card(ui, "Sleep heart rate").unit)
        assertEquals("46", card(ui, "Sleep HRV").value)
        assertEquals("25", card(ui, "Overnight stress").value)
    }

    @Test
    fun everyCardCarriesAWordsDescriptionOfItsChartInEveryRange() {
        for (days in listOf(1, 14, 30)) {
            val ui = SleepTrends.present(data(nights(30) { d, b -> full(b, d) }), days, utc)
            for (c in ui.cards) {
                assertTrue(c.description.contains(c.title), "${c.title} at $days: ${c.description}")
                assertTrue(c.description.length > c.title.length + 10, "${c.title} at $days: ${c.description}")
            }
        }
    }

    @Test
    fun theFortnightDescriptionNamesTheDaysWithDataAndTheRange() {
        val points = nights(14) { d, b -> point(d, score = 60 + b, minutes = 400) }
        val score = card(SleepTrends.present(data(points), 14, utc), "Sleep score")

        assertTrue(score.description.contains("14 days with data"), score.description)
        assertTrue(score.description.contains("ranging from 60 to 73"), score.description)
    }

    @Test
    fun theFortnightShowsTheUsualBandOnceTheBaselineIsThere() {
        val flat = card(SleepTrends.present(data(nights(14) { d, b -> point(d, score = if (b == 0) 72 else 70) }), 14, utc), "Sleep score")
        val thin = card(SleepTrends.present(data(nights(3) { d, b -> point(d, score = 70) }), 14, utc), "Sleep score")

        assertNotNull(flat.chart?.band, "13 earlier nights build a usual band")
        assertNull(thin.chart?.band, "two earlier nights are too few for a band")
    }

    @Test
    fun theWindowEndsOnTheNewestNightNotOnTheClock() {
        // The data's last day, not today, is where the line ends: a ring not synced for a week still draws its last nights.
        val ui = SleepTrends.present(SleepTrendsData(nights(14) { d, _ -> point(d, score = 70) }, endDay = last), 14, utc)

        assertEquals("6", card(ui, "Sleep score").xLabels.last().text)
    }

    @Test
    fun anEmptyWindowStillGivesTheCardsWithNoReadings() {
        val ui = SleepTrends.present(data(emptyList()), 14, utc)

        assertEquals(7, ui.cards.size)
        for (c in ui.cards) {
            assertNull(c.value)
            assertTrue(c.description.contains("no data"), c.description)
        }
    }

    @Test
    fun theRangeIsEchoedAndTheNoteTellsWhatTheChartsShow() {
        val fortnight = SleepTrends.present(data(nights(14) { d, b -> full(b, d) }), 14, utc)
        val one = SleepTrends.present(data(nights(14) { d, b -> full(b, d) }), 1, utc)

        assertEquals(14, fortnight.days)
        assertEquals(1, one.days)
        assertTrue(fortnight.note.contains("one night"), fortnight.note)
        assertTrue(one.note.contains("above, within or below"), one.note)
    }
}
