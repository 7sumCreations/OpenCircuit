package io.github.opencircuit.app.today

import io.github.opencircuit.app.ui.charts.TrendGeometry
import io.github.opencircuit.health.EnergyProfile
import io.github.opencircuit.ringkit.BaselineTrend
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.GoalHistory
import io.github.opencircuit.ringkit.HRSample
import io.github.opencircuit.ringkit.StepWindow
import io.github.opencircuit.ringkit.SwiftFormat
import io.github.opencircuit.ringkit.UserProfile
import io.github.opencircuit.ringkit.WellnessBalance
import io.github.opencircuit.store.DayActivityInputs
import java.time.LocalDate
import java.time.ZoneId

/** The readiness card over 14 or 30 days: the range's average ring, its trend line and one sentence against usual. */
data class ReadinessRangeUi(
    val days: Int,
    /** The average of the days that have a score, rounded; null when none has. */
    val score: Int?,
    val tier: WellnessBalance.Tier?,
    val tierWord: String?,
    val glyph: String?,
    val fraction: Float,
    /** One sentence: the average and where the range sits against usual, or why there is nothing to show. */
    val synthesis: String,
    /** One value per day of the range, oldest first; null for a day with no score (no point, never 0). */
    val values: List<Double?>,
    val chart: TrendGeometry,
    val xLabels: List<AxisLabel>,
    val tickLabels: List<Pair<Float, String>>,
    val description: String,
)

/**
 * Readiness day by day over 14 or 30 days, from the window Today already loaded — no read of its
 * own, and computed only once a range is picked (1 day is the readiness card as it was).
 *
 * Each day is scored as the readiness card scores it for that day in the day browser
 * ([TodayDashboard]): `WellnessBalance.anchoredScore` from the night keyed on the day (its sleep
 * score and overnight stress, a 0 meaning "not computed") and the day's Activity Score once it is
 * above 0, from the same calorie estimate as the Calories card ([CaloriesGoals.activityScore]) over
 * the day's own activity inputs. Those inputs are taken from the window exactly as the store's one
 * day reader (`LocalStore.dayActivityInputs`) takes them. A day with no night keyed on it, or no sleep
 * score, has no point — never a 0; the chart bridges the gap.
 *
 * "Usual" is the app's one usual rule ([BaselineTrend], as every trend card): the mean of the days
 * before the latest, with its deadband, drawn as the band on the chart; the sentence says where the
 * latest day sits against it, so the words and the chart agree.
 */
object ReadinessSeries {

    /** One day's readiness; [score] null when the day has no night keyed on it or no sleep score. */
    data class Point(val day: LocalDate, val score: Int?)

    /** The smallest move, in points, that reads as above or below usual. */
    private const val USUAL_FLOOR = 3.0

    /** [day]'s activity inputs, taken from [window] exactly as the store's one day reader reads them. */
    fun dayInputs(window: TodayWindowInputs, day: LocalDate, zone: ZoneId): DayActivityInputs {
        val dayStart = day.atStartOfDay(zone).toInstant()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        val keysFrom = day.minusDays(2).atStartOfDay(zone).toInstant()
        val keysTo = day.plusDays(2).atStartOfDay(zone).toInstant()
        val stepsFrom = dayStart.minusSeconds(DayActivityInputs.STEP_WINDOW_LOOKBACK_SECONDS)
        return DayActivityInputs(
            day = day,
            heartRate = window.hr.filter { !it.start.isBefore(dayStart) && it.start.isBefore(dayEnd) }
                .map { HRSample(it.value.toInt(), it.start, it.end) },
            steps = window.dailies.firstOrNull { it.day == dayStart }?.steps,
            stepWindows = window.stepDeltas.filter { !it.start.isBefore(stepsFrom) && it.start.isBefore(dayEnd) }
                .map { StepWindow(it.start, it.end, it.delta.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) },
            // The window the night shows (edited times once edited), of the latest night that ended in the day.
            sleepWindow = window.nightsAround
                .filter { !it.night.isBefore(keysFrom) && it.night.isBefore(keysTo) }
                .filter { it.inBedEnd.isAfter(it.inBedStart) && !it.inBedEnd.isBefore(dayStart) && it.inBedEnd.isBefore(dayEnd) }
                .maxByOrNull { it.inBedEnd }?.let { DateInterval(it.inBedStart, it.inBedEnd) },
        )
    }

    /** The [days] days ending on [endDay], oldest first, each with its readiness. */
    fun points(
        trends: TodayTrends,
        window: TodayWindowInputs,
        endDay: LocalDate,
        days: Int,
        zone: ZoneId,
        goals: GoalHistory.Goals = TodayDashboard.GOALS,
        profile: UserProfile = EnergyProfile.DEFAULT,
    ): List<Point> {
        val pointsByDay = trends.points.associateBy { it.date }
        return (days - 1 downTo 0).map { back ->
            val day = endDay.minusDays(back.toLong())
            val dayStart = day.atStartOfDay(zone).toInstant()
            val point = pointsByDay[dayStart]
            val sleepScore = point?.sleepScore?.takeIf { it > 0 }
            val score = if (dayStart !in trends.nightKeys || sleepScore == null) {
                null
            } else {
                // Activity joins only once the day has some, as on the card.
                val activity = CaloriesGoals.activityScore(dayInputs(window, day, zone), day, zone, goals, profile)?.score?.takeIf { it > 0 }
                WellnessBalance.anchoredScore(
                    WellnessBalance.Input(sleepScore = sleepScore, overnightStress = point.stressScore?.takeIf { it > 0 }, activityScore = activity),
                )?.score
            }
            Point(day, score)
        }
    }

    /** The range card for [points] (oldest first). */
    fun present(points: List<Point>): ReadinessRangeUi {
        val days = points.size
        val values = points.map { it.score?.toDouble() }
        val scored = values.filterNotNull()
        val average = if (scored.isEmpty()) null else SwiftFormat.rounded(scored.sum() / scored.size).toInt()
        val trend = BaselineTrend.evaluate(
            points.mapNotNull { p -> p.score?.let { BaselineTrend.Point(p.day.atStartOfDay(ZoneId.of("UTC")).toInstant(), it.toDouble()) } },
            minAbsoluteDelta = USUAL_FLOOR,
        )
        val usual = trend?.usualRange
        val chart = TrendGeometry.of(values, usual, mean = trend?.baselineMean)
        val tier = average?.let { WellnessBalance.Tier.of(it) }
        val direction = trend?.direction
        val synthesis = when {
            average == null -> "No readiness in these $days days: readiness needs a night with a sleep score."
            usual == null || direction == null -> "Average $average over $days days; still learning your usual."
            else -> {
                val position = when (direction) {
                    BaselineTrend.Direction.ABOVE -> "above"
                    BaselineTrend.Direction.WITHIN -> "within"
                    BaselineTrend.Direction.BELOW -> "below"
                }
                "Average $average over $days days; your latest day is $position your usual ${whole(usual.start)} to ${whole(usual.endInclusive)}."
            }
        }
        val description = if (average == null) {
            "Readiness over the last $days days. $synthesis"
        } else {
            "Readiness over the last $days days, estimate, average $average out of 100, ${TodayDashboard.tierWord(tier!!)}. $synthesis"
        }
        return ReadinessRangeUi(
            days = days,
            score = average,
            tier = tier,
            tierWord = tier?.let(TodayDashboard::tierWord),
            glyph = tier?.let(TodayDashboard::glyph),
            fraction = (average ?: 0) / 100f,
            synthesis = synthesis,
            values = values,
            chart = chart,
            xLabels = xLabels(points.map { it.day }),
            tickLabels = chart.ticks.map { it.y to whole(it.value) },
            description = description,
        )
    }

    private fun whole(value: Double): String = SwiftFormat.rounded(value).toInt().toString()

    /** Every third day back from the last over 14 days, every seventh over 30: the day of the month. */
    private fun xLabels(days: List<LocalDate>): List<AxisLabel> {
        val n = days.size
        if (n == 0) return emptyList()
        val every = if (n > 14) 7 else 3
        return (n - 1 downTo 0 step every).reversed().map { i -> AxisLabel(if (n <= 1) 0.5f else i.toFloat() / (n - 1), days[i].dayOfMonth.toString()) }
    }
}
