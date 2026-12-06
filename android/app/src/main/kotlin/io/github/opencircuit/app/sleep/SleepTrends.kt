package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.today.AxisLabel
import io.github.opencircuit.app.today.TileNumber
import io.github.opencircuit.app.ui.charts.TrendGeometry
import io.github.opencircuit.ringkit.BaselineTrend
import io.github.opencircuit.ringkit.TrendsEngine
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The nightly values the trend cards read: one point per night, and the last day the window ends on. */
data class SleepTrendsData(val points: List<TrendsEngine.DailyPoint>, val endDay: LocalDate)

/**
 * One trend card: its figure, where it sits against usual, and (for 14 and 30 days) its chart.
 * [values] is one slot per day, null for a night with no value (never a zero).
 */
data class TrendCardUi(
    val title: String,
    val value: String?,
    val unit: String,
    val position: String?,
    val values: List<Double?>,
    val chart: TrendGeometry?,
    val xLabels: List<AxisLabel>,
    val tickLabels: List<Pair<Float, String>>,
    val description: String,
)

/** The trend section: [days] is 1, 14 or 30. */
data class SleepTrendsUi(val days: Int, val cards: List<TrendCardUi>, val note: String)

/**
 * The eight sleep trend cards (score, overnight stress, duration, nightly skin temperature, sleep
 * heart rate, HRV, SpO2, breathing rate), pure over the per-night values. The window ends on the
 * newest night's day, so a ring not synced for a while still draws its last nights. A night with no
 * value on a day has no point; the skin temperature card exists only when some night in the data
 * has one. Over 14 and 30 days the card draws the line with the usual band; over 1 day it says that
 * night's value and whether it is above, within or below the usual of the 14 days it ends.
 */
object SleepTrends {
    val RANGES: List<Int> = listOf(1, 14, 30)

    /** How many days the usual is judged over for a single night. */
    private const val USUAL_DAYS = 14

    private class Metric(
        val title: String,
        val unit: String,
        val spoken: String,
        val floor: Double,
        val number: TileNumber,
        val pick: (TrendsEngine.DailyPoint) -> Double?,
    )

    private val METRICS = listOf(
        Metric("Sleep score", "", "points", 3.0, TileNumber.WHOLE) { it.sleepScore?.toDouble() },
        Metric("Overnight stress", "", "points", 3.0, TileNumber.WHOLE) { it.stressScore?.toDouble() },
        Metric("Sleep duration", "", "", 30.0, TileNumber.DURATION) { it.sleepMinutes?.toDouble() },
        Metric("Skin temperature", "°C", "degrees Celsius", 0.3, TileNumber.ONE_DECIMAL) { it.skinTempC },
        Metric("Sleep heart rate", "bpm", "beats per minute", 2.0, TileNumber.WHOLE) { it.sleepHRAvg },
        Metric("Sleep HRV", "ms", "milliseconds", 3.0, TileNumber.WHOLE) { it.sleepHRVAvg },
        Metric("Sleep SpO₂", "%", "percent", 1.0, TileNumber.WHOLE) { p -> p.sleepSpO2Avg?.let { it * 100 } },
        Metric("Breathing rate", "/ min", "breaths per minute", 0.5, TileNumber.ONE_DECIMAL) { it.sleepRRAvg },
    )

    fun present(data: SleepTrendsData, days: Int, zone: ZoneId): SleepTrendsUi {
        require(days in RANGES) { "trends show 1, 14 or 30 days" }
        val byDay = data.points.associateBy { LocalDate.ofInstant(it.date, zone) }
        val anyTemp = data.points.any { (it.skinTempC ?: 0.0) > 0 }
        val shown = METRICS.filter { it.title != "Skin temperature" || anyTemp }
        val cards = shown.map { card(it, byDay, data.endDay, days, zone) }
        val note = if (days == 1) {
            "One night: its value and whether it is above, within or below your usual. A night with no reading says so."
        } else {
            "Daily averages over the last $days days. Each dot is one night; a night with no reading is left blank."
        }
        return SleepTrendsUi(days, cards, note)
    }

    private fun card(metric: Metric, byDay: Map<LocalDate, TrendsEngine.DailyPoint>, endDay: LocalDate, days: Int, zone: ZoneId): TrendCardUi {
        fun slots(count: Int): List<Pair<LocalDate, Double?>> = (count - 1 downTo 0).map { back ->
            val day = endDay.minusDays(back.toLong())
            day to byDay[day]?.let(metric.pick)?.takeIf { it > 0 && it.isFinite() }
        }
        fun series(window: List<Pair<LocalDate, Double?>>): List<BaselineTrend.Point> =
            window.mapNotNull { (day, v) -> v?.let { BaselineTrend.Point(day.atStartOfDay(zone).toInstant(), it) } }

        if (days == 1) {
            val window = slots(USUAL_DAYS)
            val tonight = window.last().second
            val trend = BaselineTrend.evaluate(series(window), minAbsoluteDelta = metric.floor)
            val position = if (tonight == null) {
                null
            } else {
                when (trend?.direction) {
                    BaselineTrend.Direction.ABOVE -> "above your usual"
                    BaselineTrend.Direction.WITHIN -> "within your usual"
                    BaselineTrend.Direction.BELOW -> "below your usual"
                    null -> "still learning your usual"
                }
            }
            val text = tonight?.let(metric.number::format)
            val words = if (text == null) {
                "${metric.title}: no reading."
            } else {
                "${metric.title}: ${listOf(text, metric.spoken).filter(String::isNotEmpty).joinToString(" ")}, $position."
            }
            return TrendCardUi(metric.title, text, metric.unit, position, listOf(tonight), null, emptyList(), emptyList(), words)
        }

        val window = slots(days)
        val values = window.map { it.second }
        val trend = BaselineTrend.evaluate(series(window), minAbsoluteDelta = metric.floor)
        val usual = trend?.usualRange
        val chart = TrendGeometry.of(values, usual, mean = trend?.baselineMean)
        val last = values.lastOrNull()
        val description = TrendGeometry.describeTrend(
            metric.title, values, metric.spoken, usual, metric.number::format, LONG.format(endDay), last,
        )
        return TrendCardUi(
            title = metric.title,
            value = last?.let(metric.number::format),
            unit = metric.unit,
            position = null,
            values = values,
            chart = chart,
            xLabels = xLabels(window.map { it.first }),
            tickLabels = chart.ticks.map { it.y to metric.number.format(it.value) },
            description = description,
        )
    }

    /** Every third day back from the last over 14 days, every seventh over 30: the day of the month. */
    private fun xLabels(days: List<LocalDate>): List<AxisLabel> {
        val n = days.size
        val every = if (n > 14) 7 else 3
        return (n - 1 downTo 0 step every).reversed().map { i -> AxisLabel(if (n <= 1) 0.5f else i.toFloat() / (n - 1), days[i].dayOfMonth.toString()) }
    }

    private val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
}
