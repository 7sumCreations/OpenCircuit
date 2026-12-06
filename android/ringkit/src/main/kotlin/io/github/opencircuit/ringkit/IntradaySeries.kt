package io.github.opencircuit.ringkit

// One metric through one day, ready to chart: the readings bucketed so a ring's dense data stays
// readable, the line broken wherever a bucket is empty, and the reading nearest a touch.
//
// Port of the ring-only kernel of upstream ios/OpenCircuitKit/Sources/OpenCircuitKit/IntradaySeries.swift
// (@ 2d07e550, the last MIT commit to touch it; the global pin stays b1c2fdd, see PORTING.md): `Point`,
// `Bucket`, `bucketWidth`, `buckets`, `runs`, `nearest`, and `day`, which ties them to one span.
//
// Not carried, on purpose: upstream cuts the day into the stretches each DEVICE owned (a ring and a
// Zepp strap, `DeviceOwnership`) and keeps one series and one average per device. This app drives the
// ring only, so the day is one span and one series, and there is no per-device average.
//
// The rule it carries: never bridge a gap. A bucket with no readings ends the line (`runs`); a ring off
// its charger for an hour is a hole in the chart, not a straight line across it.
//
// Pure value types over `Instant` and `Double`, so every rule is covered without a store. Where
// Kotlin differs from the Swift, and why (recorded in PORTING.md):
//  - Bucket edges are exact: the index is a floor division on whole nanoseconds, never a rounded
//    `Double` quotient, so a reading one nanosecond before an edge stays in the earlier bucket.
//    Negative offsets (a reading before the grid's origin) floor, they do not truncate toward zero.
//  - Readings that are NaN or infinite are dropped: they cannot be averaged or drawn, and Swift's
//    `min()` / `max()` over a NaN give an order-dependent answer.
//  - Equal times keep the order given (a stable sort); Swift's `sorted` does not promise that.

import java.time.Duration
import java.time.Instant

object IntradaySeries {

    /** One reading at its own time, in display units. */
    data class Point(val time: Instant, val value: Double)

    /**
     * The readings of one bucket, half-open `[start, end)`. Never empty: a bucket with no reading is
     * not a bucket, it is a gap.
     */
    data class Bucket(
        val start: Instant,
        val end: Instant,
        val min: Double,
        val max: Double,
        val mean: Double,
        val count: Int,
    ) {
        /** Where the bucket is drawn on the time axis. */
        val mid: Instant get() = start.plusNanos(Duration.between(start, end).toNanos() / 2)
    }

    /**
     * One metric's day: [span] is the day, [points] its readings oldest first (what touch-to-scrub
     * reads exact values from), [buckets] the readings at [bucketWidth], and [runs] the buckets cut at
     * every empty bucket, each run one unbroken line (a single-bucket run is a dot).
     */
    data class Day(
        val span: DateInterval,
        val points: List<Point>,
        val bucketWidth: Duration,
        val buckets: List<Bucket>,
        val runs: List<List<Bucket>>,
    ) {
        val isEmpty: Boolean get() = points.isEmpty()
    }

    /** The bucket widths a series may use, narrowest first: 5, 10, 15, 20, 30 and 60 minutes. */
    val WIDTHS: List<Duration> = listOf(5L, 10L, 15L, 20L, 30L, 60L).map { Duration.ofMinutes(it) }

    /** The share of the spacings the "typical" spacing sits under. */
    private const val TYPICAL_SPACING_PERCENTILE = 0.9

    /**
     * The narrowest of [WIDTHS] at least twice the series' own typical spacing, so a ring reading at
     * its usual cadence (with jitter under half a step) leaves no bucket empty, and an empty bucket
     * really is a gap. A per-minute ring gets 5 minutes; a 5-minute cadence gets 10. Sparser than every
     * 30 minutes: an hour. Fewer than two readings, or only equal times: the narrowest.
     *
     * "Typical" is the 90th percentile of the spacings, not the median: one ring can read at two
     * cadences in a day (every 5 minutes asleep and every 15 awake), and a median set by the denser
     * one would leave the sparser one's hours as scattered dots. A real outage (the ring off charging
     * for an hour) is one spacing among hundreds, so it never sets the width.
     */
    fun bucketWidth(times: List<Instant>): Duration {
        val sorted = times.sorted()
        val gaps = ArrayList<Long>()
        for (i in 1 until sorted.size) {
            val gap = Duration.between(sorted[i - 1], sorted[i]).toNanos()
            if (gap > 0) gaps += gap
        }
        if (gaps.isEmpty()) return WIDTHS.first()
        gaps.sort()
        // The same double arithmetic as upstream's `Int((Double(n - 1) * 0.9).rounded(.down))`.
        val typical = gaps[Math.floor((gaps.size - 1) * TYPICAL_SPACING_PERCENTILE).toInt()]
        return WIDTHS.firstOrNull { it.toNanos() >= 2 * typical } ?: WIDTHS.last()
    }

    /**
     * [points] in buckets of [width] on a grid aligned to [origin] (the day's start), each bucket
     * clipped to [span]. Points outside [span] and readings that are not finite numbers are ignored.
     * Only buckets with readings are returned, oldest first. A [width] of zero or less gives none.
     */
    fun buckets(points: List<Point>, span: DateInterval, width: Duration, origin: Instant): List<Bucket> {
        val widthNanos = width.toNanos()
        if (widthNanos <= 0) return emptyList()
        val groups = java.util.TreeMap<Long, MutableList<Double>>()
        for (p in points) {
            if (p.time !in span || !p.value.isFinite()) continue
            val index = Math.floorDiv(Duration.between(origin, p.time).toNanos(), widthNanos)
            groups.getOrPut(index) { ArrayList() } += p.value
        }
        return groups.map { (index, values) ->
            val start = maxOf(origin.plusNanos(index * widthNanos), span.start)
            val end = minOf(origin.plusNanos((index + 1) * widthNanos), span.end)
            Bucket(start, end, values.min(), values.max(), values.sum() / values.size, values.size)
        }
    }

    /**
     * [buckets] (oldest first) cut wherever one bucket does not end where the next starts: an empty
     * bucket between them is a gap, and the line never bridges it.
     */
    fun runs(buckets: List<Bucket>): List<List<Bucket>> {
        val out = ArrayList<MutableList<Bucket>>()
        for (bucket in buckets) {
            val last = out.lastOrNull()?.last()
            if (last != null && last.end == bucket.start) out.last() += bucket else out += mutableListOf(bucket)
        }
        return out
    }

    /**
     * [points] over [day]: the readings inside it oldest first (equal times keep the order given),
     * bucketed at the series' own cadence ([bucketWidth]) unless [width] is given.
     */
    fun day(points: List<Point>, day: DateInterval, width: Duration? = null): Day {
        val own = points.filter { it.time in day }.sortedBy { it.time }
        val w = width ?: bucketWidth(own.map { it.time })
        val b = buckets(own, day, w, day.start)
        return Day(day, own, w, b, runs(b))
    }

    /**
     * The reading nearest [time] in [day]: touch-to-scrub's exact value. On a tie the earlier reading
     * wins. Null for a day with no readings.
     */
    fun nearest(time: Instant, day: Day): Point? {
        var best: Point? = null
        var bestDistance = Long.MAX_VALUE
        for (p in day.points) {
            val distance = Math.abs(Duration.between(time, p.time).toNanos())
            if (distance < bestDistance) {
                best = p
                bestDistance = distance
            }
        }
        return best
    }
}
