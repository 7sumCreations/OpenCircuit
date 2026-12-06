package io.github.opencircuit.app

import io.github.opencircuit.app.today.ReadinessSeries
import io.github.opencircuit.app.today.TodayNight
import io.github.opencircuit.app.today.TodayTrends
import io.github.opencircuit.app.today.TodayWindowInputs
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.HRSample
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.ringkit.StepWindow
import io.github.opencircuit.ringkit.WellnessBalance
import io.github.opencircuit.store.DailySteps
import io.github.opencircuit.store.StepSample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Readiness over a range, from the window Today already loaded. Each day's activity inputs are what
 * the store's one day reader would give for it (its heart rate, its step total — not recorded is
 * not 0 — the step windows from a day before its start, and the sleep window of the latest night
 * that ended in it, as the night shows it); each day's score is the readiness card's own
 * `anchoredScore`; a day with no night or no sleep score has no point, never a 0.
 */
class ReadinessSeriesTest {

    private val london: ZoneId = ZoneId.of("Europe/London")
    private val day = LocalDate.of(2026, 10, 20) // BST: 2026-10-19T23:00Z .. 2026-10-20T23:00Z
    private fun at(text: String): Instant = Instant.parse(text)
    private fun hr(start: String, bpm: Double) = QuantitySample(MetricKind.HEART_RATE, at(start), value = bpm)
    private fun night(key: String, start: String, end: String, score: Int = 80, stress: Int = 30) =
        TodayNight(at(key), asleepMin = 420, sleepScore = score, stressScore = stress, skinTempC = 33.5, inBedStart = at(start), inBedEnd = at(end))

    @Test
    fun aDaysInputsAreWhatTheDayReaderReadsForIt() {
        val window = TodayWindowInputs(
            hr = listOf(
                hr("2026-10-19T22:59:59Z", 70.0), // the day before
                hr("2026-10-19T23:00:00Z", 61.0), // local midnight: in
                hr("2026-10-20T09:30:00Z", 128.0),
                hr("2026-10-20T23:00:00Z", 80.0), // the next day
            ),
            dailies = listOf(DailySteps(at("2026-10-19T23:00:00Z"), 2_900, at("2026-10-21T00:00:00Z"))),
            stepDeltas = listOf(
                StepSample(at("2026-10-18T22:59:59Z"), at("2026-10-18T23:30:00Z"), 5, false), // 24 h + 1 s before the start: out
                StepSample(at("2026-10-18T23:00:00Z"), at("2026-10-18T23:30:00Z"), 7, false), // exactly 24 h before: in
                StepSample(at("2026-10-20T09:00:00Z"), at("2026-10-20T10:00:00Z"), 2_500, false),
                StepSample(at("2026-10-20T23:15:00Z"), at("2026-10-20T23:30:00Z"), 90, false), // the next day: out
            ),
            nightsAround = listOf(
                night("2026-10-18T23:00:00Z", "2026-10-18T21:00:00Z", "2026-10-19T06:00:00Z"), // ended the day before
                night("2026-10-19T23:00:00Z", "2026-10-19T21:30:00Z", "2026-10-20T05:45:00Z"),
                // Keyed on the day AFTER, but it ended inside the day: the later end wins.
                night("2026-10-20T23:00:00Z", "2026-10-20T13:00:00Z", "2026-10-20T14:30:00Z"),
            ),
        )

        val inputs = ReadinessSeries.dayInputs(window, day, london)

        assertEquals(day, inputs.day)
        assertEquals(listOf(HRSample(61, at("2026-10-19T23:00:00Z")), HRSample(128, at("2026-10-20T09:30:00Z"))), inputs.heartRate)
        assertEquals(2_900L, inputs.steps)
        assertEquals(
            listOf(StepWindow(at("2026-10-18T23:00:00Z"), at("2026-10-18T23:30:00Z"), 7), StepWindow(at("2026-10-20T09:00:00Z"), at("2026-10-20T10:00:00Z"), 2_500)),
            inputs.stepWindows,
        )
        assertEquals(DateInterval(at("2026-10-20T13:00:00Z"), at("2026-10-20T14:30:00Z")), inputs.sleepWindow)
    }

    @Test
    fun aDayWithNoStepTotalHasNoStepsNotZeroAndAnEmptyNightIsNoWindow() {
        val window = TodayWindowInputs(nightsAround = listOf(night("2026-10-19T23:00:00Z", "2026-10-20T05:00:00Z", "2026-10-20T05:00:00Z")))
        val inputs = ReadinessSeries.dayInputs(window, day, london)
        assertNull(inputs.steps)
        assertNull(inputs.sleepWindow)
        assertEquals(emptyList(), inputs.heartRate)
    }

    @Test
    fun aDayWithoutANightOrWithoutASleepScoreHasNoPointNeverAZero() {
        val utc = ZoneId.of("UTC")
        val nights = listOf(
            night("2026-10-18T00:00:00Z", "2026-10-17T22:00:00Z", "2026-10-18T06:00:00Z", score = 82, stress = 40),
            night("2026-10-20T00:00:00Z", "2026-10-19T22:00:00Z", "2026-10-20T06:00:00Z", score = 0, stress = 40), // no score
        )
        val window = TodayWindowInputs(nights = nights, nightsAround = nights)
        val points = ReadinessSeries.points(TodayTrends.of(window, utc), window, LocalDate.of(2026, 10, 20), 3, utc)

        assertEquals(listOf(LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 20)), points.map { it.day })
        val expected = WellnessBalance.anchoredScore(WellnessBalance.Input(sleepScore = 82, overnightStress = 40))!!.score
        assertEquals(listOf(expected, null, null), points.map { it.score }, "no night on the 19th, no score on the 20th: no points")
    }

    @Test
    fun aDaysActivityJoinsItsScoreOnlyOnceItHasSome() {
        val utc = ZoneId.of("UTC")
        val nights = listOf(night("2026-10-20T00:00:00Z", "2026-10-19T22:00:00Z", "2026-10-20T06:00:00Z", score = 70, stress = 50))
        val heartRate = (0 until 60).map { QuantitySample(MetricKind.HEART_RATE, at("2026-10-20T12:00:00Z").plusSeconds(it * 60L), value = 150.0) }
        val active = TodayWindowInputs(
            nights = nights, nightsAround = nights, hr = heartRate,
            dailies = listOf(DailySteps(at("2026-10-20T00:00:00Z"), 9_000, at("2026-10-21T00:00:00Z"))),
        )
        val idle = TodayWindowInputs(nights = nights, nightsAround = nights)
        val day = LocalDate.of(2026, 10, 20)

        val withActivity = ReadinessSeries.points(TodayTrends.of(active, utc), active, day, 1, utc).single().score!!
        val sleepOnly = ReadinessSeries.points(TodayTrends.of(idle, utc), idle, day, 1, utc).single().score!!

        assertEquals(WellnessBalance.anchoredScore(WellnessBalance.Input(sleepScore = 70, overnightStress = 50))!!.score, sleepOnly)
        assertTrue(withActivity != sleepOnly, "an active day's activity score joins its readiness")
    }

    @Test
    fun theRangeCardAveragesTheDaysWithAScoreAndLeavesTheOthersOut() {
        val start = LocalDate.of(2026, 10, 1)
        val scores = listOf(80, null, 70, 90, 85, null, 75)
        val ui = ReadinessSeries.present(scores.mapIndexed { i, s -> ReadinessSeries.Point(start.plusDays(i.toLong()), s) })

        assertEquals(7, ui.days)
        assertEquals(listOf(80.0, null, 70.0, 90.0, 85.0, null, 75.0), ui.values, "a day with no score is no point")
        assertEquals(80, ui.score, "(80 + 70 + 90 + 85 + 75) / 5")
        assertEquals(WellnessBalance.Tier.GOOD, ui.tier)
        assertEquals("Good", ui.tierWord)
        assertEquals(0.8f, ui.fraction)
        // Usual: the mean of the days before the latest (81.25) +/- the larger of 3 and half their spread (3.70): 78 to 85.
        assertEquals("Average 80 over 7 days; your latest day is below your usual 78 to 85.", ui.synthesis)
        assertTrue(ui.description.startsWith("Readiness over the last 7 days, estimate, average 80 out of 100, Good."), ui.description)
    }

    @Test
    fun theSentenceSaysAboveOrBelowUsualAndStillLearningOnAThinRange() {
        val start = LocalDate.of(2026, 10, 1)
        fun ui(vararg s: Int?) = ReadinessSeries.present(s.mapIndexed { i, v -> ReadinessSeries.Point(start.plusDays(i.toLong()), v) })

        assertEquals("Average 75 over 6 days; your latest day is below your usual 77 to 83.", ui(80, 80, 79, 81, 80, 50).synthesis)
        assertEquals("Average 83 over 6 days; your latest day is above your usual 77 to 83.", ui(80, 80, 79, 81, 80, 98).synthesis)
        assertEquals("Average 80 over 6 days; your latest day is within your usual 77 to 83.", ui(80, 80, 79, 81, 80, 80).synthesis)
        assertEquals("Average 80 over 3 days; still learning your usual.", ui(80, null, 80).synthesis)
        assertEquals("No readiness in these 3 days: readiness needs a night with a sleep score.", ui(null, null, null).synthesis)
        assertNull(ui(null, null, null).score)
    }
}
