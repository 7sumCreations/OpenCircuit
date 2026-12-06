package io.github.opencircuit.app.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.opencircuit.ringkit.SleepProvenance
import io.github.opencircuit.ringkit.SleepSegment
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The colours a [HypnogramChart] draws with, one per row; the labels' ink is text-grade. */
data class HypnogramColours(
    val awake: Color,
    val rem: Color,
    val light: Color,
    val deep: Color,
    val grid: Color,
    val label: Color,
    val selection: Color,
) {
    fun of(row: HypnogramGeometry.Row): Color = when (row) {
        HypnogramGeometry.Row.AWAKE -> awake
        HypnogramGeometry.Row.REM -> rem
        HypnogramGeometry.Row.LIGHT -> light
        HypnogramGeometry.Row.DEEP -> deep
    }
}

/**
 * The night's stages over time: one row per stage (Awake on top, Deep at the bottom), a block for
 * each stored segment, step lines between touching blocks and a time axis. It draws only what
 * [HypnogramGeometry] says is plotted — a night with no stored timeline is the screen's empty text,
 * never a drawn guess. A segment the wearer entered is drawn faded.
 *
 * A tap picks the block under it, or the nearest within a 24 dp reach, and [onSelect] gets that
 * block's start time (a tap on the picked block again clears it), as [HypnogramGeometry.nextSelection] decides.
 * [description] is what a screen reader says for the chart; the screen's stage list holds every block.
 */
@Composable
fun HypnogramChart(
    segments: List<SleepSegment>,
    zone: ZoneId,
    colours: HypnogramColours,
    description: String,
    selected: Instant?,
    onSelect: (Instant?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plotted = HypnogramGeometry.plotted(segments)
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colours.label, fontSize = 11.sp)
    val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)
    val first = plotted.firstOrNull()?.start
    val last = plotted.maxOfOrNull { it.end }
    Canvas(
        modifier
            .semantics { contentDescription = description }
            .pointerInput(plotted, selected) {
                detectTapGestures { at ->
                    if (first == null || last == null) return@detectTapGestures
                    val left = HypnogramGutters.leftDp(fontScale).dp.toPx()
                    val width = (size.width - left).coerceAtLeast(1f)
                    val fraction = (at.x - left) / width
                    // A touch in the label gutter or past the plot's end picks nothing.
                    if (fraction < 0f || fraction > 1f) return@detectTapGestures
                    val span = Duration.between(first, last)
                    val time = first.plusNanos((span.toNanos() * fraction.toDouble()).toLong())
                    val slop = HypnogramGeometry.slopFor(plotted, width / density)
                    // The picked block is kept as its own start, so the screen's readout and the highlight read the same block.
                    onSelect(HypnogramGeometry.nextSelection(time, selected, plotted, slop)?.let { HypnogramGeometry.segmentNear(it, plotted, slop)?.start })
                }
            },
    ) {
        val left = HypnogramGutters.leftDp(fontScale).dp.toPx()
        val bottom = HypnogramGutters.bottomDp(fontScale).dp.toPx()
        val plotWidth = (size.width - left).coerceAtLeast(1f)
        val plotHeight = (size.height - bottom).coerceAtLeast(1f)
        val rows = HypnogramGeometry.Row.entries
        val rowHeight = plotHeight / rows.size
        fun rowTop(row: HypnogramGeometry.Row) = rows.indexOf(row) * rowHeight
        for (row in rows) {
            val y = rowTop(row) + rowHeight / 2
            drawLine(colours.grid, Offset(left, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            val text = measurer.measure(row.label, labelStyle)
            drawText(text, topLeft = Offset(0f, y - text.size.height / 2f))
        }
        if (first == null || last == null) return@Canvas
        val totalMillis = Duration.between(first, last).toMillis().coerceAtLeast(1L).toDouble()
        fun x(t: Instant): Float = left + (Duration.between(first, t).toMillis() / totalMillis).toFloat() * plotWidth
        val blockHeight = rowHeight * 0.7f
        val inset = (rowHeight - blockHeight) / 2
        for (t in HypnogramGeometry.transitions(plotted)) {
            drawLine(
                colours.grid,
                Offset(x(t.time), rowTop(t.from) + rowHeight / 2),
                Offset(x(t.time), rowTop(t.to) + rowHeight / 2),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
        // Even a very short block gets a hairline of width, so it can be seen as well as tapped.
        val minWidth = 1.dp.toPx()
        val picked = selected?.let { HypnogramGeometry.segment(it, plotted) }
        for (s in plotted) {
            val row = HypnogramGeometry.row(s.stage) ?: continue
            val faded = s.provenance != SleepProvenance.MEASURED
            val topLeft = Offset(x(s.start), rowTop(row) + inset)
            val blockSize = Size((x(s.end) - x(s.start)).coerceAtLeast(minWidth), blockHeight)
            drawRect(colours.of(row).copy(alpha = if (faded) 0.45f else 1f), topLeft, blockSize)
            if (s === picked) drawRect(colours.selection, topLeft, blockSize, style = Stroke(width = 2.dp.toPx()))
        }
        // The first and last times and the middle are enough on a phone.
        for (t in listOf(first, first.plusMillis((totalMillis / 2).toLong()), last)) {
            val text = measurer.measure(clock.format(t), labelStyle)
            val tx = (x(t) - text.size.width / 2f).coerceIn(left, (size.width - text.size.width).coerceAtLeast(left))
            drawText(text, topLeft = Offset(tx, plotHeight + 4.dp.toPx()))
        }
    }
}

/**
 * The row labels and the time axis are text and grow with the font, so the gutters grow with it
 * too (never below their designed size); otherwise a large font draws the labels over the blocks.
 */
object HypnogramGutters {
    private const val LEFT = 44f
    private const val BOTTOM = 22f

    fun leftDp(fontScale: Float): Float = LEFT * fontScale.coerceAtLeast(1f)

    fun bottomDp(fontScale: Float): Float = BOTTOM * fontScale.coerceAtLeast(1f)
}
