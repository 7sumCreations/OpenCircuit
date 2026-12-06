package io.github.opencircuit.app.ui.charts

import io.github.opencircuit.ringkit.IntradaySeries
import io.github.opencircuit.store.StepSample
import java.time.Duration
import java.time.Instant

/** One hour's step total as a bar in the unit box: [x] and [width] across the day, [height] 0 → 1 of the busiest hour. */
data class HourBar(val hour: Int, val steps: Long, val x: Float, val width: Float, val height: Float)

/** A day of steps as one bar per hour with steps; an hour with none has no bar. */
data class HourlyBars(val bars: List<HourBar>, val slots: Int, val busiest: Long) {
    companion object {
        /**
         * [steps] summed by the hour each window started in, counted from [dayStart] over [slots] hours (24,
         * or 23 / 25 on a clock-change day). A window that began before the day but ends inside it is counted
         * in the first hour; one that ends before the day or starts after it is not this day's.
         */
        fun of(steps: List<StepSample>, dayStart: Instant, slots: Int): HourlyBars {
            val dayEnd = dayStart.plus(Duration.ofHours(slots.toLong()))
            val perHour = LongArray(slots)
            for (s in steps) {
                if (!s.end.isAfter(dayStart) || !s.start.isBefore(dayEnd) || s.delta <= 0) continue
                val from = if (s.start.isBefore(dayStart)) dayStart else s.start
                val hour = Duration.between(dayStart, from).toHours().toInt().coerceIn(0, slots - 1)
                perHour[hour] += s.delta
            }
            val busiest = perHour.maxOrNull() ?: 0L
            val bars = perHour.withIndex().filter { it.value > 0 }.map { (hour, n) ->
                HourBar(hour, n, hour / slots.toFloat(), 1f / slots, n / busiest.toFloat())
            }
            return HourlyBars(bars, slots, busiest)
        }
    }
}

/**
 * One metric's day as it is drawn: [lines] for runs of two or more buckets, [dots] for a run of one,
 * all in the unit box (x 0 → 1 across the day, y 0 at the top). A bucket with no readings is a gap and
 * is never bridged: each run is its own line.
 */
data class IntradayGeometry(
    val lines: List<List<ChartPoint>>,
    val dots: List<ChartPoint>,
    val yMin: Double,
    val yMax: Double,
    val ticks: List<Tick>,
) {
    companion object {
        /** The y domain is the buckets' means widened by 15 % of their span each side (a flat series gets a little height). */
        fun of(day: IntradaySeries.Day): IntradayGeometry {
            if (day.buckets.isEmpty()) return IntradayGeometry(emptyList(), emptyList(), 0.0, 1.0, emptyList())
            val means = day.buckets.map { it.mean }
            val lo = means.min()
            val hi = means.max()
            val span = hi - lo
            val pad = if (span > 0) span * TrendGeometry.Y_PADDING / 2 else maxOf(kotlin.math.abs(hi) * 0.1, 1.0)
            val yMin = lo - pad
            val yMax = hi + pad
            fun y(v: Double): Float = ((yMax - v) / (yMax - yMin)).toFloat()
            val width = day.span.duration.toMillis().coerceAtLeast(1L).toDouble()
            fun point(b: IntradaySeries.Bucket): ChartPoint =
                ChartPoint((Duration.between(day.span.start, b.mid).toMillis() / width).toFloat().coerceIn(0f, 1f), y(b.mean))
            val lines = day.runs.filter { it.size >= 2 }.map { run -> run.map(::point) }
            val dots = day.runs.filter { it.size == 1 }.map { point(it.single()) }
            val ticks = listOf(0.0, 0.5, 1.0).map { f -> (yMin + (yMax - yMin) * (0.15 + 0.7 * f)).let { Tick(it, y(it)) } }
            return IntradayGeometry(lines, dots, yMin, yMax, ticks)
        }
    }
}
