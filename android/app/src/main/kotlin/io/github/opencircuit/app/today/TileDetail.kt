package io.github.opencircuit.app.today

import io.github.opencircuit.app.ui.charts.HourlyBars
import io.github.opencircuit.app.ui.charts.IntradayGeometry
import io.github.opencircuit.app.ui.charts.TrendGeometry
import io.github.opencircuit.ringkit.BaselineTrend
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.IntradaySeries
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.TemperatureUnit
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The live measure a detail offers under its chart: only the two vitals the ring reads on demand. */
enum class DetailMeasure { HEART_RATE, SPO2 }

/** One day of the detail's window: the chart's slot, the table's row and the read-out's words ("Mon 19 Oct: 48 ms"). */
data class DetailRow(val day: LocalDate, val label: String, val value: String?, val readout: String)

/** A MIN / AVG / MAX figure. */
data class DetailStat(val label: String, val value: String, val spoken: String)

/** An x-axis label at [x] (0 → 1 across the chart). */
data class AxisLabel(val x: Float, val text: String)

/**
 * A tile's trend screen: the headline, the chart already placed (band, mean rule, the day shown as
 * the emphasised last point), its axis labels, the rows behind it (oldest first, one per chart
 * slot), MIN / AVG / MAX, "N of M days", the usual range line, what the number is, the chart in
 * words, and which Measure (if any) sits under it.
 */
data class TileDetailUi(
    val metric: TodayTile.Metric,
    val days: Int,
    val title: String,
    val subtitle: String,
    val value: String?,
    val unit: String,
    val qualifier: String,
    val delta: String?,
    val direction: TileDirection?,
    val chart: TrendGeometry,
    val xLabels: List<AxisLabel>,
    val rows: List<DetailRow>,
    val stats: List<DetailStat>,
    val count: String,
    val usual: String,
    val about: String,
    val description: String,
    val measure: DetailMeasure?,
    /** The window this detail needs is still loading: the chart and figures wait for it. */
    val loading: Boolean = false,
    /** The chart's tick heights (0 at the top) and their labels, in the tile's own number format. */
    val tickLabels: List<Pair<Float, String>> = emptyList(),
    /** The 1 day range's own picture (a timeline, hourly bars or the night's stages); null on 14 and 30 days. */
    val intraday: IntradayUi? = null,
    /** A sentence under the chart that is true of the metric on every range (steps: connected time only), or of its 1 day view. */
    val note: String? = null,
)

/** What a detail draws on its 1 day range, already placed. */
sealed interface IntradayUi {
    /** Readings through the day: runs of buckets as lines, a lone bucket as a dot, an empty bucket a gap. */
    data class Timeline(val geometry: IntradayGeometry, val xLabels: List<AxisLabel>, val tickLabels: List<Pair<Float, String>>) : IntradayUi

    /** Steps, one bar per hour. */
    data class Bars(val bars: HourlyBars, val xLabels: List<AxisLabel>, val tickLabels: List<Pair<Float, String>>) : IntradayUi

    /** The night's stored stages (empty when none was recorded). */
    data class Night(val segments: List<SleepSegment>, val zone: ZoneId) : IntradayUi
}

/** Builds a tile's trend screen, as upstream `MetricDetailView` (MIT `2d07e550`) does: the tile rebuilt over the chosen window. */
object TileDetailPresenter {

    /** The three ranges offered: one day (an intraday view), fourteen and thirty days. */
    val RANGES: List<Int> = listOf(1, 14, 30)

    /**
     * [metric]'s trend over the [days] days ending on [day], from a load covering at least that
     * window. Pure: the clock and the zone are inputs; numbers through the tile's own formatter.
     */
    fun present(trends: TodayTrends, metric: TodayTile.Metric, days: Int, day: LocalDate, now: Instant, zone: ZoneId): TileDetailUi {
        require(days in RANGES) { "a detail shows 1, 14 or 30 days" }
        // The 1 day range keeps the usual two-week headline, delta and baseline; only its picture is its own.
        val tile = TodayTiles.build(
            metric, trends.points, trends.restingHR, TemperatureUnit.CELSIUS, windowDays = if (days == 1) TodayTiles.WINDOW_DAYS else days, now = now, zone = zone,
            heartRateRanges = trends.heartRateRanges, shownDay = day,
        )
        val daily = daily(trends, metric, days, day, now, zone, tile)
        return when {
            days == 1 -> oneDay(daily, metric, tile, trends.intraday, day, zone)
            metric == TodayTile.Metric.STEPS -> daily.copy(note = STEPS_NOTE)
            else -> daily
        }
    }

    /** True of the steps count on every range: the ring counts steps only while it is connected to the phone. */
    const val STEPS_NOTE: String = "Counts steps only while the ring is connected to this phone."

    /** Said under the 1 day view of resting heart rate: it is a daily figure, so the day's own heart rate is shown. */
    const val RESTING_HR_NOTE: String = "Resting heart rate is one figure for the whole day, so this shows the day's heart rate instead."

    /** The 1 day view of [metric] on [day]: the headline of [daily], the day's own picture instead of the daily chart. */
    private fun oneDay(daily: TileDetailUi, metric: TodayTile.Metric, tile: TodayTile, intraday: DayIntraday, day: LocalDate, zone: ZoneId): TileDetailUi {
        val dayStart = day.atStartOfDay(zone).toInstant()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        val long = LONG.format(day)
        val hours = Duration.between(dayStart, dayEnd).toHours().toInt()
        val row = daily.rows.takeLast(1)
        val base = daily.copy(chart = TrendGeometry.of(emptyList(), null), rows = row, tickLabels = emptyList(), xLabels = emptyList(), stats = emptyList(), usual = "")
        fun stat(label: String, spoken: String, v: Double) = DetailStat(label, tile.format(v), "$spoken ${listOf(tile.format(v), tile.spokenUnit).filter(String::isNotEmpty).joinToString(" ")}")
        fun hourLabels(): List<AxisLabel> = listOf(0, 6, 12, 18, 24).map { AxisLabel(it / 24f, "%02d:00".format(Locale.ROOT, it)) }
        return when (metric) {
            TodayTile.Metric.STEPS -> {
                val bars = HourlyBars.of(intraday.steps, dayStart, hours)
                val total = bars.bars.sumOf { it.steps }
                base.copy(
                    intraday = IntradayUi.Bars(bars, hourLabels(), listOf(1f to "0", 0f to TileNumber.GROUPED.format(bars.busiest.toDouble()))),
                    count = if (bars.bars.isEmpty()) "no steps counted" else "${TileNumber.GROUPED.format(total.toDouble())} steps in ${bars.bars.size} ${if (bars.bars.size == 1) "hour" else "hours"}",
                    description = if (bars.bars.isEmpty()) "Steps chart, no steps counted on $long"
                    else "Steps by hour on $long, ${TileNumber.GROUPED.format(total.toDouble())} steps in ${bars.bars.size} ${if (bars.bars.size == 1) "hour" else "hours"}, busiest hour ${TileNumber.GROUPED.format(bars.busiest.toDouble())}.",
                    note = STEPS_NOTE,
                )
            }
            TodayTile.Metric.SLEEP -> base.copy(
                intraday = IntradayUi.Night(intraday.hypnogram, zone),
                count = if (intraday.hypnogram.isEmpty()) "no night stored" else "1 night",
                description = if (intraday.hypnogram.isEmpty()) "No stored sleep stages for the night ending $long"
                else "Sleep stages for the night ending $long, ${intraday.hypnogram.size} stage blocks.",
            )
            else -> {
                val points = when (metric) {
                    TodayTile.Metric.HEART_RATE, TodayTile.Metric.RESTING_HR -> intraday.heartRate
                    TodayTile.Metric.HRV -> intraday.hrv
                    TodayTile.Metric.SPO2 -> intraday.spo2
                    TodayTile.Metric.RESPIRATORY_RATE -> intraday.respiratoryRate
                    else -> intraday.skinTemp
                }
                val series = IntradaySeries.day(points, DateInterval(dayStart, dayEnd))
                val geometry = IntradayGeometry.of(series)
                val values = series.points.map { it.value }
                val n = values.size
                val title = if (metric == TodayTile.Metric.RESTING_HR) "Heart rate" else tile.title
                val count = "$n ${if (n == 1) "reading" else "readings"}"
                val stats = if (values.isEmpty()) emptyList() else listOf(
                    stat("MIN", "Lowest", values.min()),
                    stat("AVG", "Average", values.sum() / n),
                    stat("MAX", "Highest", values.max()),
                )
                val lo = values.minOrNull()?.let(tile::format)
                val hi = values.maxOrNull()?.let(tile::format)
                val unitWords = tile.spokenUnit.takeIf(String::isNotEmpty)
                val range = if (lo == hi) listOfNotNull(lo, unitWords).joinToString(" ") else "from $lo to $hi" + (unitWords?.let { " $it" } ?: "")
                base.copy(
                    intraday = IntradayUi.Timeline(geometry, hourLabels(), geometry.ticks.map { it.y to tile.format(it.value) }),
                    stats = stats,
                    count = if (n == 0) "0 readings" else count,
                    description = if (n == 0) "$title chart, no readings on $long" else "$title on $long, $count, $range.",
                    note = if (metric == TodayTile.Metric.RESTING_HR) RESTING_HR_NOTE else null,
                )
            }
        }
    }

    /** The daily view (14 or 30 days; a one day range reuses its headline) of [tile] for [metric]. */
    private fun daily(trends: TodayTrends, metric: TodayTile.Metric, days: Int, day: LocalDate, now: Instant, zone: ZoneId, tile: TodayTile): TileDetailUi {
        val isToday = day == LocalDate.ofInstant(now, zone)
        val usual = tile.trend?.usualRange
        val unitWords = tile.unit.takeIf(String::isNotEmpty)
        fun withUnit(v: String) = listOfNotNull(v, unitWords).joinToString(" ")
        // Today's steps are a running total: the chart keeps complete days only (a growing total would
        // plot as a cliff), but the day's row and words carry the total so far, never "no reading".
        val runningTotal = tile.valueText?.takeIf { metric == TodayTile.Metric.STEPS && isToday && tile.valueDate == day.atStartOfDay(zone).toInstant() }
        val rows = tile.days.zip(tile.values) { start, v ->
            val d = LocalDate.ofInstant(start, zone)
            val label = SHORT.format(d)
            if (runningTotal != null && d == day) {
                DetailRow(d, label, runningTotal, "$label: $runningTotal so far")
            } else {
                DetailRow(d, label, v?.let(tile::format), "$label: ${v?.let { withUnit(tile.format(it)) } ?: "no reading"}")
            }
        }
        val present = tile.values.filterNotNull()
        val stats = if (present.isEmpty()) emptyList() else listOf(
            "MIN" to "Lowest" to present.min(),
            "AVG" to "Average" to present.fold(0.0) { a, v -> a + v } / present.size,
            "MAX" to "Highest" to present.max(),
        ).map { (labels, v) -> DetailStat(labels.first, tile.format(v), "${labels.second} ${listOf(tile.format(v), tile.spokenUnit).filter(String::isNotEmpty).joinToString(" ")}") }
        val freshness = tile.freshnessText(now, zone)
        val chart = TrendGeometry.of(tile.values, usual, mean = tile.trend?.baselineMean)
        val description = TrendGeometry.describeTrend(
            tile.title, tile.values, tile.spokenUnit, usual, tile::format, LONG.format(day), tile.values.lastOrNull(),
        ).let { words ->
            if (runningTotal == null) words else words.substringBeforeLast("${LONG.format(day)}: ") + "${LONG.format(day)}: $runningTotal ${tile.spokenUnit} so far."
        }
        return TileDetailUi(
            metric = metric,
            days = days,
            title = tile.title,
            subtitle = if (isToday) "Ending today" else "Ending ${SHORT.format(day)}",
            value = tile.valueText,
            unit = tile.unit,
            qualifier = tile.qualifier.replaceFirstChar { it.titlecase(Locale.ROOT) } + (freshness?.let { " · $it" } ?: ""),
            delta = tile.deltaText,
            direction = tile.statedTrend?.direction?.let {
                when (it) {
                    BaselineTrend.Direction.ABOVE -> TileDirection.UP
                    BaselineTrend.Direction.WITHIN -> TileDirection.FLAT
                    BaselineTrend.Direction.BELOW -> TileDirection.DOWN
                }
            },
            chart = chart,
            xLabels = xLabels(rows, isToday),
            rows = rows,
            stats = stats,
            count = "${present.size} of ${tile.values.size} days",
            usual = tile.rangeText,
            about = TodayTiles.what(metric),
            description = description,
            measure = when (metric) {
                TodayTile.Metric.HEART_RATE -> DetailMeasure.HEART_RATE
                TodayTile.Metric.SPO2 -> DetailMeasure.SPO2
                else -> null
            },
            // The axis speaks the tile's own number format (grouped steps, durations for sleep).
            tickLabels = chart.ticks.map { it.y to tile.format(it.value) },
        )
    }

    /** Every third day back from the last over 14 days, every seventh over 30; the last reads "Today" on today. */
    private fun xLabels(rows: List<DetailRow>, isToday: Boolean): List<AxisLabel> {
        val n = rows.size
        val every = if (n > 14) 7 else 3
        return (n - 1 downTo 0 step every).reversed().map { i ->
            val text = if (i == n - 1 && isToday) TODAY else rows[i].day.dayOfMonth.toString()
            AxisLabel(if (n <= 1) 0.5f else i.toFloat() / (n - 1), text)
        }
    }

    private val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
}
