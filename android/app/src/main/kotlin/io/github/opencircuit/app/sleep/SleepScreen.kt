package io.github.opencircuit.app.sleep

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.ui.LocalTones
import io.github.opencircuit.app.ui.charts.HypnogramChart
import io.github.opencircuit.app.ui.charts.HypnogramColours
import io.github.opencircuit.app.ui.charts.HypnogramGeometry
import java.time.Instant

/** The tag of the whole Sleep screen. */
const val SLEEP_SCREEN_TAG = "sleep.screen"

/** The tag of the placeholder shown until the first load lands. */
const val SLEEP_LOADING_TAG = "sleep.loading"

/** The tag of the night's headline card: asleep time, in bed, bed → wake, score. */
const val SLEEP_HEADLINE_TAG = "sleep.headline"

/** The tag of the in-bed range line ("22:45 → 05:47"). */
const val SLEEP_WINDOW_TAG = "sleep.window"

/** The tag of the hypnogram chart. */
const val SLEEP_HYPNOGRAM_TAG = "sleep.hypnogram"

/** The tag of the line that reads the tapped block out. */
const val SLEEP_READOUT_TAG = "sleep.readout"

/** The tag of the empty-state card. */
const val SLEEP_EMPTY_TAG = "sleep.empty"

/** The tag of the stage list's toggle. */
const val SLEEP_STAGE_TOGGLE_TAG = "sleep.stageToggle"

/** The tag of the stage list (one row per block). */
const val SLEEP_STAGE_LIST_TAG = "sleep.stageList"

/** What the readout says before any block is tapped. */
const val SLEEP_READOUT_HINT = "Tap a block to read its stage and time."

/** What a night with no stored timeline says in place of the chart. */
const val SLEEP_NO_TIMELINE = "No stage timeline was recorded for this night."

/**
 * The Sleep tab: the night's headline (time asleep, time in bed, bed → wake, score with its tier
 * word) over its hypnogram — tap a block to read its stage and time — or, with no night, the words
 * for why. Takes its whole state as a value, so it renders the same from the app or from a
 * hand-built state in a test.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepScreen(state: SleepUiState, onAction: (SleepAction) -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier.fillMaxSize().testTag(SLEEP_SCREEN_TAG),
        topBar = { TopAppBar(title = { Text("Sleep", modifier = Modifier.semantics { heading() }) }) },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val night = state.night
            val empty = state.empty
            when {
                night != null -> NightCard(night)
                empty != null -> EmptyCard(empty, onAction)
                else -> Card(
                    modifier = Modifier.fillMaxWidth().height(LOADING_HEIGHT).testTag(SLEEP_LOADING_TAG).clearAndSetSemantics { },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                ) { }
            }
        }
    }
}

private val LOADING_HEIGHT = 280.dp
private val CHART_HEIGHT = 172.dp

@Composable
private fun EmptyCard(empty: SleepEmptyUi, onAction: (SleepAction) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(SLEEP_EMPTY_TAG)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(empty.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(empty.body, style = MaterialTheme.typography.bodyMedium)
            if (empty.showLatest) {
                Button(onClick = { onAction(SleepAction.ShowLatest) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Show the latest night") }
            }
        }
    }
}

@Composable
private fun NightCard(night: SleepNightUi) {
    val tones = LocalTones.current
    // The picked block's start; a different night starts with nothing picked.
    var selected by remember(night.key) { mutableStateOf<Instant?>(null) }
    var listOpen by remember(night.key) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.testTag(SLEEP_HEADLINE_TAG).semantics(mergeDescendants = true) { contentDescription = night.description }) {
                Text(night.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                night.subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(night.asleep, style = MaterialTheme.typography.headlineMedium)
                            Text(" asleep", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        night.inBed?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        night.window?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(SLEEP_WINDOW_TAG)) }
                    }
                    night.score?.let { score ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(score.toString(), style = MaterialTheme.typography.headlineMedium)
                            Text("score", style = MaterialTheme.typography.labelSmall)
                            // The tier is a word and a glyph, never colour alone.
                            Text("${night.glyph.orEmpty()} ${night.tierWord.orEmpty()}".trim(), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            if (night.edited) {
                Text("Edited", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (!night.hasTimeline) {
                Text(SLEEP_NO_TIMELINE, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val colours = HypnogramColours(
                    awake = Color(tones.tierNeeds), rem = Color(tones.heart), light = Color(tones.tierGood), deep = Color(tones.tierExcellent),
                    grid = Color(tones.ink3).copy(alpha = 0.5f), label = Color(tones.ink2), selection = Color(tones.ink),
                )
                HypnogramChart(
                    segments = night.hypnogram,
                    zone = night.zone,
                    colours = colours,
                    description = "Hypnogram, ${night.window?.replace(" → ", " to ") ?: "the night"}: ${night.stageRows.size} blocks. The stage list below reads every block.",
                    selected = selected,
                    onSelect = { selected = it },
                    modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT).testTag(SLEEP_HYPNOGRAM_TAG),
                )
                val block = selected?.let { HypnogramGeometry.segment(it, night.hypnogram) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val row = block?.let { HypnogramGeometry.row(it.stage) }
                    if (row != null) {
                        val dot = when (row) {
                            HypnogramGeometry.Row.AWAKE -> tones.tierNeeds
                            HypnogramGeometry.Row.REM -> tones.heart
                            HypnogramGeometry.Row.LIGHT -> tones.tierGood
                            HypnogramGeometry.Row.DEEP -> tones.tierExcellent
                        }
                        Box(Modifier.size(10.dp).background(Color(dot), CircleShape))
                    }
                    Text(
                        if (block != null && row != null) "${row.label} · ${HypnogramGeometry.span(block, night.zone)}" else SLEEP_READOUT_HINT,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag(SLEEP_READOUT_TAG),
                    )
                }
                // Every block as a line of text, for a screen reader and anyone who wants the numbers.
                TextButton(
                    onClick = { listOpen = !listOpen },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_STAGE_TOGGLE_TAG),
                ) { Text(if (listOpen) "Hide the stage list" else "Show the stage list (${night.stageRows.size})") }
                if (listOpen) {
                    Column(Modifier.testTag(SLEEP_STAGE_LIST_TAG), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        night.stageRows.forEach { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.heightIn(min = 24.dp)) }
                    }
                }
            }
        }
    }
}
