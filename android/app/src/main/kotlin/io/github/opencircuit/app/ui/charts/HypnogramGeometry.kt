package io.github.opencircuit.app.ui.charts

import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SwiftFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The night's stages over time, as pure rules: which segments are drawn, which segment a touch reads
// out, and where the step lines go. The chart draws from these and nothing else, so the Sleep tab and
// the night browser cannot drift apart.
//
// Port of the helpers of upstream ios/OpenCircuit/Dashboard/SleepHypnogramChart.swift (@ 2d07e550, the
// last MIT commit to touch it; the global pin stays b1c2fdd, see PORTING.md): `Row`, `row`, `plotted`,
// `segment(at:in:)`, `nextSelection`, `transitions` and `span`. The drawing, the colours and the
// accessibility text are the screen's own work.
//
// Honesty rules, as upstream's: only stored or live segments are drawn (a night without a timeline never
// gets one invented here); a segment the wearer entered is drawn faded and the caller says so.
//
// Where this differs from the Swift (recorded in PORTING.md):
//  - A touch may land in the gap beside a block or on a block too narrow to hit: [segmentNear] and the
//    `slop` of [nextSelection] pick the nearest block within a reach of [TAP_SLOP_DP] dp (upstream's
//    `segment(at:in:)` is exact and stays exact; the slop is an addition, zero by default).
//  - Times are formatted in a zone the caller passes, as 24-hour digits (the app's own time style), never
//    the phone's default.
object HypnogramGeometry {

    /** One row per stage, Awake on top and Deep at the bottom (upstream's `allCases` order). */
    enum class Row(val label: String) {
        AWAKE("Awake"),
        REM("REM"),
        LIGHT("Light"),
        DEEP("Deep"),
    }

    /** A step line between two touching segments of different rows, at the start of the later one. */
    data class Transition(val time: Instant, val from: Row, val to: Row)

    /** How far a touch may land from a block and still pick it, in dp (about the half of a 48 dp target). */
    const val TAP_SLOP_DP: Float = 24f

    /** The most two segments may be apart and still be joined by a step line: the staging's epoch rounding. */
    val TOUCHING_GAP: Duration = Duration.ofMinutes(5)

    /** The row a stage is drawn on; null for [SleepStage.IN_BED], which has none. */
    fun row(stage: SleepStage): Row? = when (stage) {
        SleepStage.AWAKE -> Row.AWAKE
        SleepStage.ASLEEP_REM -> Row.REM
        SleepStage.ASLEEP_CORE -> Row.LIGHT
        SleepStage.ASLEEP_DEEP -> Row.DEEP
        SleepStage.IN_BED -> null
    }

    /** The drawable segments in time order: the in-bed span and any empty or backwards segment are left out. */
    fun plotted(segments: List<SleepSegment>): List<SleepSegment> =
        segments.filter { row(it.stage) != null && it.end.isAfter(it.start) }.sortedBy { it.start }

    /**
     * The segment under [at], or null between segments and outside the night. A time exactly on a
     * boundary belongs to the segment that STARTS there. Where segments overlap, the later one wins.
     */
    fun segment(at: Instant, plotted: List<SleepSegment>): SleepSegment? =
        plotted.lastOrNull { !at.isBefore(it.start) && at.isBefore(it.end) }

    /**
     * The segment under [time], or, when none is, the nearest segment whose edge lies within [slop]
     * (inclusive); the earlier one when two are equally near. Null when nothing is that close. A [slop]
     * of zero is exactly [segment].
     */
    fun segmentNear(time: Instant, plotted: List<SleepSegment>, slop: Duration): SleepSegment? {
        segment(time, plotted)?.let { return it }
        if (slop.isNegative || slop.isZero) return null
        var best: SleepSegment? = null
        var bestDistance = Long.MAX_VALUE
        for (s in plotted) {
            val distance = if (time.isBefore(s.start)) Duration.between(time, s.start).toNanos() else Duration.between(s.end, time).toNanos()
            if (distance <= slop.toNanos() && distance < bestDistance) {
                best = s
                bestDistance = distance
            }
        }
        return best
    }

    /** The time span [TAP_SLOP_DP] covers on a chart [chartWidthDp] wide that shows all of [plotted]; zero when nothing is plotted. */
    fun slopFor(plotted: List<SleepSegment>, chartWidthDp: Float, slopDp: Float = TAP_SLOP_DP): Duration {
        val first = plotted.firstOrNull()?.start ?: return Duration.ZERO
        val last = plotted.maxOf { it.end }
        if (!(chartWidthDp > 0f) || !(slopDp > 0f)) return Duration.ZERO
        val nanos = Duration.between(first, last).toNanos().toDouble() * slopDp / chartWidthDp
        return Duration.ofNanos(nanos.toLong())
    }

    /**
     * What a tap at [tapped] leaves selected: the tapped time when it lands on a block other than the
     * one already picked; null when it lands on the picked block again (toggle off) or on no block. With
     * a [slop] a tap beside a block picks that block; the picked block is found with the same reach.
     */
    fun nextSelection(tapped: Instant, current: Instant?, plotted: List<SleepSegment>, slop: Duration = Duration.ZERO): Instant? {
        val hit = segmentNear(tapped, plotted, slop) ?: return null
        if (current != null && segmentNear(current, plotted, slop) == hit) return null
        return tapped
    }

    /**
     * The step lines: one per change of row between two segments that touch (a gap of up to
     * [TOUCHING_GAP], the staging's epoch rounding). Segments further apart are not joined: nothing was
     * recorded between them, and a line would claim a transition nobody saw.
     */
    fun transitions(plotted: List<SleepSegment>): List<Transition> =
        plotted.zipWithNext().mapNotNull { (a, b) ->
            val from = row(a.stage) ?: return@mapNotNull null
            val to = row(b.stage) ?: return@mapNotNull null
            if (from == to || Duration.between(a.end, b.start) > TOUCHING_GAP) null else Transition(b.start, from, to)
        }

    /** "02:14 – 02:51 · 37m" (hours only past an hour: "1h 35m"), the times in [zone]. */
    fun span(segment: SleepSegment, zone: ZoneId): String {
        val seconds = Duration.between(segment.start, segment.end).toMillis() / 1000.0
        val minutes = SwiftFormat.rounded(seconds / 60).toLong()
        val length = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
        val clock = CLOCK.withZone(zone)
        return "${clock.format(segment.start)} – ${clock.format(segment.end)} · $length"
    }

    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
}
