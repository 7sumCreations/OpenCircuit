package io.github.opencircuit.app.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.ui.LocalTones
import io.github.opencircuit.app.ui.charts.TrendChart
import io.github.opencircuit.app.ui.charts.TrendChartColours
import io.github.opencircuit.app.ui.charts.TrendLegendRow

/** The tag of the whole trend section. */
const val SLEEP_TRENDS_TAG = "sleep.trends"

/** The tag of the trend card at [index] (in the order the cards are drawn). */
fun sleepTrendCardTag(index: Int): String = "sleep.trends.card.$index"

/** The tag of the chart of the trend card at [index]; a one-day card has none. */
fun sleepTrendChartTag(index: Int): String = "sleep.trends.chart.$index"

/** The tag of the range button for [days] (1, 14 or 30). */
fun sleepTrendRangeTag(days: Int): String = "sleep.trends.range.$days"

private fun rangeLabel(days: Int): String = if (days == 1) "1 day" else "$days days"

/**
 * The sleep trend section: the range control (1 day, 14 days, 30 days), then one card per metric.
 * A 14 or 30 day card draws the shared trend chart with the usual band; a 1 day card says that
 * night's figure and whether it is above, within or below the usual, and draws no line. Every card
 * carries its description as text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepTrendsSection(trends: SleepTrendsUi, onAction: (SleepAction) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(SLEEP_TRENDS_TAG), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sleep trends", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SleepTrends.RANGES.forEachIndexed { i, days ->
                SegmentedButton(
                    selected = trends.days == days,
                    onClick = { onAction(SleepAction.SetTrendRange(days)) },
                    shape = SegmentedButtonDefaults.itemShape(i, SleepTrends.RANGES.size),
                    modifier = Modifier.testTag(sleepTrendRangeTag(days)),
                ) { Text(rangeLabel(days)) }
            }
        }
        Text(trends.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // The legend explains the dashed bridge and the two dots the daily lines draw; a 1 day card has none of them.
        if (trends.days > 1 && trends.cards.any { it.chart != null }) TrendLegendRow(trendColours())
        trends.cards.forEachIndexed { i, card -> TrendCard(i, card, trends.days) }
    }
}

@Composable
private fun trendColours(): TrendChartColours {
    val tones = LocalTones.current
    return TrendChartColours(
        line = Color(tones.ink3),
        band = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
        mean = MaterialTheme.colorScheme.primary,
        accent = MaterialTheme.colorScheme.primary,
        ring = MaterialTheme.colorScheme.surfaceContainerLowest,
        grid = MaterialTheme.colorScheme.outlineVariant,
        label = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TrendCard(index: Int, card: TrendCardUi, days: Int) {
    var picked by rememberSaveable(card.title, days) { mutableStateOf<Int?>(null) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag(sleepTrendCardTag(index)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Row(verticalAlignment = Alignment.Bottom) {
                Text(card.value ?: "—", style = MaterialTheme.typography.headlineMedium)
                if (card.value != null && card.unit.isNotEmpty()) {
                    Text(" ${card.unit}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            card.position?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            card.chart?.let { chart ->
                TrendChart(
                    geometry = chart,
                    slots = card.values.size,
                    xLabels = card.xLabels.map { it.x to it.text },
                    tickLabels = card.tickLabels,
                    colours = trendColours(),
                    description = card.description,
                    selected = picked,
                    onSelect = { picked = it },
                    modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT).testTag(sleepTrendChartTag(index)),
                )
            }
            Text(card.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val CHART_HEIGHT = 140.dp
