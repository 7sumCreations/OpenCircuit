package io.github.opencircuit.app.sleep

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.ui.LocalStageTones
import io.github.opencircuit.app.ui.LocalTones
import io.github.opencircuit.app.ui.charts.HypnogramChart
import io.github.opencircuit.app.ui.charts.HypnogramColours
import io.github.opencircuit.app.ui.charts.HypnogramGeometry
import java.time.Instant
import java.time.LocalDate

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

/** The tag of the stage bar. */
const val SLEEP_STAGE_BAR_TAG = "sleep.stageBar"

/** The tag of the stage legend. */
const val SLEEP_LEGEND_TAG = "sleep.legend"

/** The tag of the asleep-window caption. */
const val SLEEP_CAPTION_TAG = "sleep.caption"

/** The tag of the overnight averages row. */
const val SLEEP_OVERNIGHT_TAG = "sleep.overnight"

/** The tag of the heart-rate-by-stage row. */
const val SLEEP_STAGE_HR_TAG = "sleep.stageHr"

/** The tag of the overnight stress row. */
const val SLEEP_STRESS_TAG = "sleep.stress"

/** The tag of the sleep-apnea card; absent when the night has none. */
const val SLEEP_OSA_TAG = "sleep.osa"

/** The tag of the skin temperature row. */
const val SLEEP_SKIN_TAG = "sleep.skin"

/** The tag of the movement row. */
const val SLEEP_MOVEMENT_TAG = "sleep.movement"

/** The tag of the naps row. */
const val SLEEP_NAPS_TAG = "sleep.naps"

/** The tag of the "Add a nap" button. */
const val SLEEP_NAP_ADD_TAG = "sleep.napAdd"

/** The tag of the [index]th nap row, which opens that nap for editing. */
fun sleepNapRowTag(index: Int): String = "sleep.nap.$index"

/** The tag of the rating card. */
const val SLEEP_RATING_TAG = "sleep.rating"

/** The tag of the row holding the nine dots. */
const val SLEEP_RATING_DOTS_TAG = "sleep.ratingDots"

/** The tag of rating dot [n] (1 to 9). */
fun sleepRatingTag(n: Int): String = "sleep.rating.$n"

/** The tag of the efficiency footer. */
const val SLEEP_EFFICIENCY_TAG = "sleep.efficiency"

/** The tag of the note above the details (unsaved, missed, not synced). */
const val SLEEP_RECENCY_TAG = "sleep.recency"

/** The tag of the caveats under the card. */
const val SLEEP_NOTICES_TAG = "sleep.notices"

/** The tag of the night strip. */
const val SLEEP_STRIP_TAG = "sleep.strip"

/** The tag of the previous-night button. */
const val SLEEP_PREVIOUS_TAG = "sleep.previous"

/** The tag of the next-night button. */
const val SLEEP_NEXT_TAG = "sleep.next"

/** The tag of the "Pick a night" button. */
const val SLEEP_PICK_TAG = "sleep.pick"

/** The tag of one day's strip cell: `sleep.day.<epoch day>`. */
fun sleepDayTag(day: LocalDate): String = "sleep.day.${day.toEpochDay()}"

/** What the readout says before any block is tapped. */
const val SLEEP_READOUT_HINT = "Tap a block to read its stage and time."

/** What a night with no stored timeline says in place of the chart. */
const val SLEEP_NO_TIMELINE = "No stage timeline was recorded for this night."

/**
 * The Sleep tab: the night strip and the night's headline (time asleep, time in bed, bed → wake,
 * score with its tier word) over its hypnogram — tap a block to read its stage and time — then
 * every row of the night in order, or, with no night, the words for why. Takes its whole state as a
 * value, so it renders the same from the app or from a hand-built state in a test.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepScreen(state: SleepUiState, onAction: (SleepAction) -> Unit, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = modifier.fillMaxSize().testTag(SLEEP_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text("Sleep", modifier = Modifier.semantics { heading() }) },
                actions = {
                    if (state.strip != null) {
                        TextButton(onClick = { picking = true }, modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_PICK_TAG)) { Text("Pick a night") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.strip?.let { NightStrip(it, onAction) }
            val night = state.night
            val empty = state.empty
            when {
                night != null -> NightCard(night, onAction)
                empty != null -> EmptyCard(empty, onAction)
                else -> Card(
                    modifier = Modifier.fillMaxWidth().height(LOADING_HEIGHT).testTag(SLEEP_LOADING_TAG).clearAndSetSemantics { },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                ) { }
            }
            state.trends?.let { SleepTrendsSection(it, onAction) }
        }
    }
    val strip = state.strip
    if (picking && strip != null) NightPicker(strip, onAction) { picking = false }
    SleepSheetHost(state.sheet, onAction)
}

private val LOADING_HEIGHT = 280.dp
private val CHART_HEIGHT = 172.dp

/** Material's date picker over the nights up to the newest stored one; a day with no night shows the empty-night words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NightPicker(strip: SleepStripUi, onAction: (SleepAction) -> Unit, onDismiss: () -> Unit) {
    val newest = strip.newest ?: strip.days.last().day
    val pickable = remember(newest) {
        object : SelectableDates {
            override fun isSelectableDate(utcMillis: Long): Boolean = !pickerDay(utcMillis).isAfter(newest)
            override fun isSelectableYear(year: Int): Boolean = year <= newest.year
        }
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = strip.selected.toEpochDay() * MILLIS_PER_DAY, selectableDates = pickable)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onAction(SleepAction.SelectNight(pickerDay(it))) }
                onDismiss()
            }) { Text("Show this night") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

private const val MILLIS_PER_DAY = 86_400_000L

private fun pickerDay(utcMillis: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(utcMillis, MILLIS_PER_DAY))

/**
 * The night browser: previous, a strip with one cell per day (a bar of hours asleep, or a dashed
 * stub for a day with no night — still tappable), next. The picked night stays in view; reaching
 * the strip's earlier end asks for a month further back.
 */
@Composable
private fun NightStrip(strip: SleepStripUi, onAction: (SleepAction) -> Unit) {
    val index = strip.days.indexOfFirst { it.day == strip.selected }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = StripCentre.firstIndex(index, strip.days.size))
    // Centre the picked night on open and on every change of pick (not when older days are added before it).
    LaunchedEffect(strip.selected) {
        val i = strip.days.indexOfFirst { it.day == strip.selected }
        list.scrollToItem(StripCentre.firstIndex(i, strip.days.size))
    }
    val reachBack = strip.hasEarlier
    LaunchedEffect(list, reachBack) {
        if (reachBack) snapshotFlow { list.firstVisibleItemIndex }.collect { if (it <= 2) onAction(SleepAction.LoadEarlier) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { strip.previous?.let { onAction(SleepAction.SelectNight(it)) } },
            enabled = strip.previous != null,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(SLEEP_PREVIOUS_TAG).semantics { contentDescription = "Previous night" },
        ) { Text("‹", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics { }) }
        LazyRow(
            state = list,
            modifier = Modifier.weight(1f).testTag(SLEEP_STRIP_TAG),
            contentPadding = PaddingValues(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(strip.days, key = { it.day.toEpochDay() }) { cell -> StripCell(cell) { onAction(SleepAction.SelectNight(cell.day)) } }
        }
        IconButton(
            onClick = { strip.next?.let { onAction(SleepAction.SelectNight(it)) } },
            enabled = strip.next != null,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(SLEEP_NEXT_TAG).semantics { contentDescription = "Next night" },
        ) { Text("›", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics { }) }
    }
}

@Composable
private fun StripCell(cell: StripDayUi, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (cell.selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (cell.selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 72.dp).testTag(sleepDayTag(cell.day)).clearAndSetSemantics {
            contentDescription = cell.description
            selected = cell.selected
            role = Role.Button
            onClick { onClick(); true }
        },
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(cell.label, style = MaterialTheme.typography.labelSmall)
            Box(
                Modifier.padding(top = 4.dp).size(width = 28.dp, height = 36.dp).drawBehind {
                    if (cell.asleepMin == null) {
                        dashedStubIn(outline)
                    } else {
                        val h = size.height * cell.fraction.coerceAtLeast(0.08f)
                        drawRect(primary, Offset(0f, size.height - h), Size(size.width, h))
                    }
                },
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.dashedStubIn(colour: Color) = dashedStub(colour)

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

/** What a notice's kind looks like beside its words: a glyph, never colour alone. */
private fun glyph(kind: NoticeKind): String = when (kind) {
    NoticeKind.UNSAVED -> "⚠"
    NoticeKind.MISSED -> "☾"
    NoticeKind.NOT_SYNCED -> "↻"
    NoticeKind.CAPTURE -> "⚡"
    NoticeKind.EDITED -> "✎"
    NoticeKind.BACK_EDGE, NoticeKind.FRONT_EDGE -> "ⓘ"
    NoticeKind.DURATION -> "ⓘ"
}

@Composable
private fun NoticeRow(notice: SleepNotice, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag("sleep.notice.${notice.kind.name}"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Text(glyph(notice.kind), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clearAndSetSemantics { })
        Text(notice.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A titled card for one row of the night. */
@Composable
private fun Section(title: String, tag: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(tag), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun EmptyText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StatRow(stats: List<Stat>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        stats.forEach { stat ->
            Column(Modifier.semantics(mergeDescendants = true) { }) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(stat.value, style = MaterialTheme.typography.headlineSmall)
                    Text(" ${stat.unit}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(stat.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NightCard(night: SleepNightUi, onAction: (SleepAction) -> Unit) {    val tones = LocalTones.current
    val stages = LocalStageTones.current
    fun stageColour(row: HypnogramGeometry.Row): Color = Color(
        when (row) {
            HypnogramGeometry.Row.AWAKE -> stages.awake
            HypnogramGeometry.Row.REM -> stages.rem
            HypnogramGeometry.Row.LIGHT -> stages.light
            HypnogramGeometry.Row.DEEP -> stages.deep
        },
    )
    fun stageColour(name: String): Color = Color(
        when (name) {
            "Awake" -> stages.awake
            "REM" -> stages.rem
            "Light" -> stages.light
            else -> stages.deep
        },
    )
    // The picked block's start; a different night starts with nothing picked.
    var selected by remember(night.key) { mutableStateOf<Instant?>(null) }
    var listOpen by remember(night.key) { mutableStateOf(false) }
    night.recency?.let { notice ->
        Card(
            modifier = Modifier.fillMaxWidth().testTag(SLEEP_RECENCY_TAG),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        ) { NoticeRow(notice, Modifier.padding(12.dp)) }
    }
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (night.edited) {
                    Text("Edited", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else {
                    Box(Modifier.size(1.dp))
                }
                TextButton(onClick = { onAction(SleepAction.OpenEditNight) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_EDIT_TAG)) { Text("Edit night") }
            }
            if (!night.hasTimeline) {
                Text(SLEEP_NO_TIMELINE, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val colours = HypnogramColours(
                    awake = Color(stages.awake), rem = Color(stages.rem), light = Color(stages.light), deep = Color(stages.deep),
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
                    if (row != null) Box(Modifier.size(10.dp).background(stageColour(row), CircleShape))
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
            if (night.stageBar.isNotEmpty()) {
                StageBar(night.stageBar, ::stageColour)
                night.caption?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(SLEEP_CAPTION_TAG)) }
            }
        }
    }

    Section("Overnight average", SLEEP_OVERNIGHT_TAG) {
        if (night.overnight.stats.isNotEmpty()) StatRow(night.overnight.stats)
        night.overnight.empty?.let { EmptyText(it) }
    }
    Section("Average heart rate by stage", SLEEP_STAGE_HR_TAG) {
        night.stageHr.rows.forEach { (stage, value) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).background(stageColour(stage), CircleShape))
                Text(stage, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
        night.stageHr.empty?.let { EmptyText(it) }
    }
    Section("Overnight stress", SLEEP_STRESS_TAG) {
        val stress = night.stress
        if (stress.score != null) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stress.score.toString(), style = MaterialTheme.typography.headlineSmall)
                Text("${stress.band.orEmpty()} · estimate", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                stress.bands.forEachIndexed { i, band ->
                    val active = i == stress.activeBand
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            band,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth(),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            Text("Stress band: score ${stress.score} sits in the ${stress.band.orEmpty()} band, one of four.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        stress.empty?.let { EmptyText(it) }
    }
    night.osa?.let { osa ->
        Section("Blood oxygen", SLEEP_OSA_TAG) {
            Text(osa.tag, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            StatRow(osa.stats)
            Text(osa.caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Section("Skin temperature", SLEEP_SKIN_TAG) {
        val skin = night.skin
        skin.value?.let { value ->
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(value, style = MaterialTheme.typography.headlineSmall)
                skin.versus?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp)) }
            }
            skin.sentence?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        if (skin.offsets.isNotEmpty()) {
            SkinOffsetBars(
                offsets = skin.offsets,
                colour = MaterialTheme.colorScheme.primary,
                centre = MaterialTheme.colorScheme.outline,
                description = "Skin temperature against your usual for the last ${skin.offsets.size} nights, ${skin.offsets.first().label} to ${skin.offsets.last().label}.",
            )
            Text("Bars show each night against your usual; up is warmer, down is cooler.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        skin.empty?.let { EmptyText(it) }
    }
    Section("Movement", SLEEP_MOVEMENT_TAG) {
        val movement = night.movement
        movement.summary?.let { summary ->
            MovementStrip(movement.levels, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.outline, summary)
            Text(summary, style = MaterialTheme.typography.bodyMedium)
        }
        movement.empty?.let { EmptyText(it) }
    }
    Section(night.naps.heading, SLEEP_NAPS_TAG) {
        night.naps.rows.forEachIndexed { i, row ->
            val key = night.naps.keys.getOrNull(i)
            if (key == null) {
                Text(row, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.heightIn(min = 28.dp))
            } else {
                // A nap row opens that nap's edit sheet; the words say so for a screen reader.
                TextButton(
                    onClick = { onAction(SleepAction.OpenEditNap(key)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(sleepNapRowTag(i)).semantics { contentDescription = "$row. Edit this nap." },
                ) { Text(row, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth()) }
            }
        }
        night.naps.empty?.let { EmptyText(it) }
        TextButton(onClick = { onAction(SleepAction.OpenAddNap) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_NAP_ADD_TAG)) { Text("Add a nap") }
    }
    Section("How did you sleep?", SLEEP_RATING_TAG) {
        RatingRow(night.rating, onAction)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Poorly", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Very well", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Text(night.efficiency, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag(SLEEP_EFFICIENCY_TAG))
    if (night.notices.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().testTag(SLEEP_NOTICES_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            night.notices.forEach { NoticeRow(it) }
        }
    }
}

/**
 * Nine tappable dots, 1 poor to 9 great, each a 48 dp target (they wrap onto a second row on a
 * narrow phone rather than shrink). The dots up to the rating are filled and every dot shows its
 * number, so the rating is never colour alone; a screen reader reads "N of 9".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RatingRow(rating: Int, onAction: (SleepAction) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = "How did you sleep? Nine dots, poorly to very well" }.testTag(SLEEP_RATING_DOTS_TAG),
horizontalArrangement = Arrangement.SpaceBetween) {
        for (n in 1..RatingDots.COUNT) {
            val filled = RatingDots.filled(n, rating)
            Box(
                Modifier
                    .sizeIn(minWidth = RatingDots.MIN_TARGET_DP.dp, minHeight = RatingDots.MIN_TARGET_DP.dp)
                    .testTag(sleepRatingTag(n))
                    .selectable(selected = n == rating, onClick = { onAction(SleepAction.Rate(n)) }, role = Role.RadioButton)
                    .clearAndSetSemantics {
                        contentDescription = RatingDots.description(n, rating)
                        selected = n == rating
                        role = Role.RadioButton
                        onClick { onAction(SleepAction.Rate(n)); true }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(32.dp).background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        n.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** The stage bar: one segment per stage sized by its share, then a legend that names each, so colour is never the only cue. */
@Composable
private fun StageBar(shares: List<StageShare>, colour: (String) -> Color) {
    // The legend's words are small text: the text-grade ink, not the outline colour (just under 4.5:1 on the card).
    val legendInk = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag(SLEEP_STAGE_BAR_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val spoken = shares.joinToString(", ") { "${it.stage} ${it.text}" }
        Canvas(Modifier.fillMaxWidth().height(16.dp).semantics { contentDescription = "Time in each stage: $spoken." }) {
            var x = 0f
            shares.forEach { share ->
                val w = size.width * share.fraction
                if (w > 0f) drawRect(colour(share.stage), Offset(x, 0f), Size(w, size.height))
                x += w
            }
        }
        Row(Modifier.fillMaxWidth().testTag(SLEEP_LEGEND_TAG), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            shares.forEach { share ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(10.dp).background(colour(share.stage), CircleShape))
                    Column {
                        Text(share.stage, style = MaterialTheme.typography.labelSmall, color = legendInk)
                        Text(share.text, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
