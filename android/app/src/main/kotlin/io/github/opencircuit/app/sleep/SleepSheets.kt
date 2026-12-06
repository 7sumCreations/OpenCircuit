package io.github.opencircuit.app.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.today.TileNumber
import io.github.opencircuit.ringkit.NapEdit
import io.github.opencircuit.ringkit.SleepEdit
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The tag of the "Edit night" button. */
const val SLEEP_EDIT_TAG = "sleep.edit"

/** The tag of the edit-night sheet. */
const val SLEEP_EDIT_SHEET_TAG = "sleep.editSheet"

/** The tag of the edit sheet's Save button. */
const val SLEEP_EDIT_SAVE_TAG = "sleep.editSave"

/** The tag of the edit sheet's Cancel button. */
const val SLEEP_EDIT_CANCEL_TAG = "sleep.editCancel"

/** The tag of the sentence under the pickers saying why Save is off. */
const val SLEEP_EDIT_ERROR_TAG = "sleep.editError"

/** The tag of the line stating the window in clock times. */
const val SLEEP_EDIT_BOUNDS_TAG = "sleep.editBounds"

/** The tag of the line saying what saving does for Health Connect. */
const val SLEEP_EDIT_FOOTER_TAG = "sleep.editFooter"

/** The tag of one picker chip: `sleep.editChip.bed`, `.onset`, `.wake`. */
fun sleepEditChipTag(field: String): String = "sleep.editChip.$field"

private val CHIP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d · HH:mm", Locale.ENGLISH)

/** The sheet open over the Sleep tab, if any. */
@Composable
internal fun SleepSheetHost(sheet: SleepSheetUi?, onAction: (SleepAction) -> Unit) {
    when (sheet) {
        null -> Unit
        is SleepSheetUi.EditNight -> EditNightSheet(sheet, onAction)
        is SleepSheetUi.Nap -> NapSheet(sheet, onAction)
    }
}

/** The tag of the nap sheet. */
const val SLEEP_NAP_SHEET_TAG = "sleep.napSheet"

/** The tag of the nap sheet's Save button. */
const val SLEEP_NAP_SAVE_TAG = "sleep.napSave"

/** The tag of the nap sheet's Cancel button. */
const val SLEEP_NAP_CANCEL_TAG = "sleep.napCancel"

/** The tag of the sentence under the nap pickers saying why Save is off. */
const val SLEEP_NAP_ERROR_TAG = "sleep.napError"

/** The tag of the line saying what saving does for Health Connect. */
const val SLEEP_NAP_FOOTER_TAG = "sleep.napFooter"

/** The tag of one nap picker chip: `sleep.napChip.start`, `.end`. */
fun sleepNapChipTag(field: String): String = "sleep.napChip.$field"

/**
 * Add nap / Edit nap: start and end as chips, the sentence for a rule broken directly under them,
 * the rules in a line, and what saving does for Health Connect, which depends on the switch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NapSheet(sheet: SleepSheetUi.Nap, onAction: (SleepAction) -> Unit) {
    var start by rememberSaveable(sheet.editing, sheet.initialStart) { mutableLongStateOf(sheet.initialStart.toEpochMilli()) }
    var end by rememberSaveable(sheet.editing, sheet.initialStart) { mutableLongStateOf(sheet.initialEnd.toEpochMilli()) }
    var picking by rememberSaveable(sheet.editing, sheet.initialStart) { mutableStateOf<String?>(null) }
    val window = NapEdit.Window(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end))
    val invalid = NapEdit.validate(window, sheet.zone, sheet.night, sheet.otherNaps, sheet.now)
    val sentence = invalid?.let(SleepEditWords::nap) ?: sheet.error
    val editing = sheet.editing != null
    ModalBottomSheet(
        onDismissRequest = { onAction(SleepAction.CloseSheet) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(SLEEP_NAP_SHEET_TAG),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (editing) "Edit nap" else "Add nap", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            PickRow("Start", "start", window.start, sheet.zone, tag = ::sleepNapChipTag) { picking = "start" }
            PickRow("End", "end", window.end, sheet.zone, tag = ::sleepNapChipTag) { picking = "end" }
            if (sentence != null) {
                Text(
                    sentence,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(SLEEP_NAP_ERROR_TAG).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            Text("Duration ${minutes(window.duration)}.", style = MaterialTheme.typography.bodyMedium)
            Text(SleepEditWords.NAP_RULES, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                SleepEditWords.napFooter(editing, sheet.healthOn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(SLEEP_NAP_FOOTER_TAG),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onAction(SleepAction.CloseSheet) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_NAP_CANCEL_TAG)) { Text("Cancel") }
                Button(
                    onClick = { onAction(SleepAction.SaveNap(window.start, window.end)) },
                    enabled = invalid == null && !sheet.saving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_NAP_SAVE_TAG),
                ) { Text("Save") }
            }
        }
    }
    when (picking) {
        "start" -> DateTimePicker(window.start, sheet.zone, { start = it.toEpochMilli() }) { picking = null }
        "end" -> DateTimePicker(window.end, sheet.zone, { end = it.toEpochMilli() }) { picking = null }
    }
}

/**
 * Edit night: in bed, fell asleep and woke up as chips that open Material's date then time pickers;
 * the sentence for what is wrong sits directly under them, the limits are said in clock times, and
 * Save stays off until the times pass the same rules the save will be judged by.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditNightSheet(sheet: SleepSheetUi.EditNight, onAction: (SleepAction) -> Unit) {
    var bed by rememberSaveable(sheet.night) { mutableLongStateOf(sheet.initial.inBedStart.toEpochMilli()) }
    var onset by rememberSaveable(sheet.night) { mutableLongStateOf(sheet.initial.sleepOnset.toEpochMilli()) }
    var wake by rememberSaveable(sheet.night) { mutableLongStateOf(sheet.initial.sleepWake.toEpochMilli()) }
    var picking by rememberSaveable(sheet.night) { mutableStateOf<String?>(null) }
    val times = SleepEdit.Times(Instant.ofEpochMilli(bed), Instant.ofEpochMilli(onset), Instant.ofEpochMilli(wake))
    val invalid = sheet.opened.validate(times)
    val sentence = invalid?.let { SleepEditWords.night(it, sheet.opened.bounds, sheet.zone) } ?: sheet.error
    ModalBottomSheet(
        onDismissRequest = { onAction(SleepAction.CloseSheet) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(SLEEP_EDIT_SHEET_TAG),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Edit night", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            PickRow("In bed", "bed", times.inBedStart, sheet.zone) { picking = "bed" }
            PickRow("Fell asleep", "onset", times.sleepOnset, sheet.zone) { picking = "onset" }
            PickRow("Woke up", "wake", times.sleepWake, sheet.zone) { picking = "wake" }
            if (sentence != null) {
                Text(
                    sentence,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(SLEEP_EDIT_ERROR_TAG).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            Text(
                "Asleep ${minutes(times.asleepWindowDuration)} · In bed ${minutes(times.inBedDuration)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                SleepEditWords.boundsFooter(sheet.opened.bounds, sheet.zone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(SLEEP_EDIT_BOUNDS_TAG),
            )
            Text(
                "Time before \"Fell asleep\" counts as awake in bed. Changing the sleep window updates the estimate without changing your ring's original recording.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                SleepEditWords.nightFooter(sheet.healthOn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(SLEEP_EDIT_FOOTER_TAG),
            )
            if (sheet.opened.base == SleepEditSource.Base.WHOLE_WINDOW_ASSERTED) {
                Text(
                    "This night's recording is no longer held, so the whole window you set counts as time you slept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onAction(SleepAction.CloseSheet) }, modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_EDIT_CANCEL_TAG)) { Text("Cancel") }
                Button(
                    onClick = { onAction(SleepAction.SaveNight(times)) },
                    enabled = invalid == null && !sheet.saving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SLEEP_EDIT_SAVE_TAG),
                ) { Text("Save") }
            }
        }
    }
    when (picking) {
        "bed" -> DateTimePicker(times.inBedStart, sheet.zone, { bed = it.toEpochMilli() }) { picking = null }
        "onset" -> DateTimePicker(times.sleepOnset, sheet.zone, { onset = it.toEpochMilli() }) { picking = null }
        "wake" -> DateTimePicker(times.sleepWake, sheet.zone, { wake = it.toEpochMilli() }) { picking = null }
    }
}

@Composable
private fun PickRow(label: String, field: String, value: Instant, zone: ZoneId, tag: (String) -> String = ::sleepEditChipTag, onClick: () -> Unit) {
    val shown = CHIP_FORMAT.withZone(zone).format(value)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.heightIn(min = 48.dp).testTag(tag(field)).semantics { contentDescription = "$label, $shown. Tap to change." },
        ) { Text(shown) }
    }
}

private fun minutes(d: Duration): String = TileNumber.DURATION.format(d.toMinutes().toDouble())

private const val MILLIS_PER_DAY = 86_400_000L

/** Material's date picker, then its time picker; [onPicked] hears the chosen instant in [zone]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateTimePicker(initial: Instant, zone: ZoneId, onPicked: (Instant) -> Unit, onDismiss: () -> Unit) {
    val start = initial.atZone(zone)
    var date by remember { mutableStateOf<LocalDate?>(null) }
    val chosen = date
    if (chosen == null) {
        val state = rememberDatePickerState(initialSelectedDateMillis = start.toLocalDate().toEpochDay() * MILLIS_PER_DAY)
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = { state.selectedDateMillis?.let { date = LocalDate.ofEpochDay(Math.floorDiv(it, MILLIS_PER_DAY)) } ?: onDismiss() }) { Text("Next") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        ) { DatePicker(state) }
    } else {
        val state = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    onPicked(chosen.atTime(LocalTime.of(state.hour, state.minute)).atZone(zone).toInstant())
                    onDismiss()
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
}
