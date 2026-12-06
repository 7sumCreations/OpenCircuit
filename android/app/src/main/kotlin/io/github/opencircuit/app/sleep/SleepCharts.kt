package io.github.opencircuit.app.sleep

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * The night's movement as one bar per epoch: still is a hairline, light is half height, active is
 * full height. [description] is what a screen reader says (the sentence beside the chart).
 */
@Composable
fun MovementStrip(levels: List<Int>, colour: Color, baseline: Color, description: String, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = description }) {
        if (levels.isEmpty()) return@Canvas
        val slot = size.width / levels.size
        val barWidth = (slot * 0.7f).coerceAtLeast(1f)
        drawLine(baseline, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), strokeWidth = 1f)
        levels.forEachIndexed { i, level ->
            val fraction = when (level) {
                2 -> 1f
                1 -> 0.5f
                else -> 0f
            }
            if (fraction > 0f) {
                val h = size.height * fraction
                drawRect(colour, Offset(i * slot + (slot - barWidth) / 2, size.height - h), Size(barWidth, h))
            }
        }
    }
}

/**
 * Each night's skin temperature against the usual: a bar up for warmer, down for cooler, on a
 * centre line, scaled to the largest offset (at least half a degree so a flat fortnight stays flat).
 */
@Composable
fun SkinOffsetBars(offsets: List<SkinBar>, colour: Color, centre: Color, description: String, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
        if (offsets.isEmpty()) return@Canvas
        val reach = maxOf(0.5, offsets.maxOf { abs(it.offsetC) }).toFloat()
        val mid = size.height / 2
        val slot = size.width / offsets.size
        val barWidth = (slot * 0.6f).coerceAtLeast(2f)
        drawLine(centre, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        offsets.forEachIndexed { i, bar ->
            val h = (abs(bar.offsetC).toFloat() / reach) * (mid - 2f)
            val top = if (bar.offsetC >= 0) mid - h else mid
            drawRect(colour, Offset(i * slot + (slot - barWidth) / 2, top), Size(barWidth, h.coerceAtLeast(1f)))
        }
    }
}

/** A dashed outline the size of a strip cell with no night: still tappable, plainly empty. */
fun DrawScope.dashedStub(colour: Color) {
    drawRect(colour, style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
}
