package io.github.opencircuit.app.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One metric through one day: each run of buckets is its own line, a run of one is a dot, and the
 * space of an empty bucket is left empty (the chart never joins across a gap). Labels at the right
 * are the y values, the time of day sits underneath. It draws only what [geometry] placed.
 */
@Composable
fun IntradayTimelineChart(
    geometry: IntradayGeometry,
    xLabels: List<Pair<Float, String>>,
    tickLabels: List<Pair<Float, String>>,
    colours: TrendChartColours,
    description: String,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colours.label, fontSize = 11.sp)
    Canvas(modifier.semantics { contentDescription = description }) {
        val right = TrendChartGutters.rightDp(fontScale).dp.toPx()
        val bottom = TrendChartGutters.bottomDp(fontScale).dp.toPx()
        val w = (size.width - right).coerceAtLeast(1f)
        val h = (size.height - bottom).coerceAtLeast(1f)
        fun at(p: ChartPoint) = Offset(p.x * w, p.y * h)
        drawGrid(measurer, labelStyle, tickLabels, colours, w, h)
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (line in geometry.lines) {
            val path = Path()
            line.forEachIndexed { i, p -> at(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
            drawPath(path, colours.line, style = stroke)
        }
        for (dot in geometry.dots) drawCircle(colours.line, radius = 3.dp.toPx(), center = at(dot))
        drawXLabels(measurer, labelStyle, xLabels, w, h)
    }
}

/** A day's steps as one bar per hour with steps, the busiest hour reaching the top of the box. */
@Composable
fun HourlyBarsChart(
    bars: HourlyBars,
    xLabels: List<Pair<Float, String>>,
    tickLabels: List<Pair<Float, String>>,
    colours: TrendChartColours,
    description: String,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colours.label, fontSize = 11.sp)
    Canvas(modifier.semantics { contentDescription = description }) {
        val right = TrendChartGutters.rightDp(fontScale).dp.toPx()
        val bottom = TrendChartGutters.bottomDp(fontScale).dp.toPx()
        val w = (size.width - right).coerceAtLeast(1f)
        val h = (size.height - bottom).coerceAtLeast(1f)
        drawGrid(measurer, labelStyle, tickLabels, colours, w, h)
        val gap = 1.dp.toPx()
        for (bar in bars.bars) {
            val height = bar.height * h
            drawRect(colours.accent, topLeft = Offset(bar.x * w + gap, h - height), size = Size((bar.width * w - 2 * gap).coerceAtLeast(1f), height))
        }
        drawXLabels(measurer, labelStyle, xLabels, w, h)
    }
}

private fun DrawScope.drawGrid(measurer: TextMeasurer, style: TextStyle, tickLabels: List<Pair<Float, String>>, colours: TrendChartColours, w: Float, h: Float) {
    for ((fy, label) in tickLabels) {
        val y = fy * h
        drawLine(colours.grid, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
        val text = measurer.measure(label, style)
        drawText(text, topLeft = Offset(w + 6.dp.toPx(), y - text.size.height / 2f))
    }
}

private fun DrawScope.drawXLabels(measurer: TextMeasurer, style: TextStyle, labels: List<Pair<Float, String>>, w: Float, h: Float) {
    for ((fx, label) in labels) {
        val text = measurer.measure(label, style)
        val x = (fx * w - text.size.width / 2f).coerceIn(0f, (w - text.size.width).coerceAtLeast(0f))
        drawText(text, topLeft = Offset(x, h + 6.dp.toPx()))
    }
}
