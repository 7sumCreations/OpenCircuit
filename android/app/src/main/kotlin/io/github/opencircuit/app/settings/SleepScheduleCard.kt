package io.github.opencircuit.app.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The tag of the Sleep schedule card. */
const val SETTINGS_SCHEDULE_CARD_TAG = "settings.schedule"

/** The tag of the row that turns the sleep schedule on or off (the whole row is the switch). */
const val SETTINGS_SCHEDULE_SWITCH_TAG = "settings.schedule.switch"

/** The tag of the bedtime row. */
const val SETTINGS_SCHEDULE_BED_TAG = "settings.schedule.bed"

/** The tag of the wake time row. */
const val SETTINGS_SCHEDULE_WAKE_TAG = "settings.schedule.wake"

/**
 * The sleep schedule: a switch (off until turned on), and the bedtime and wake time. The two time
 * rows are always drawn, so the defaults can be read; while the schedule is off they are shown
 * dimmed and can not be tapped, and a line says so. Tapping a time opens a 24-hour time picker.
 */
@Composable
internal fun SleepScheduleCard(card: ScheduleUi, onAction: (SettingsAction) -> Unit) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Card(modifier = Modifier.fillMaxWidth().testTag(SETTINGS_SCHEDULE_CARD_TAG)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Sleep schedule", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(SETTINGS_SCHEDULE_SWITCH_TAG)
                    .toggleable(value = card.enabled, role = Role.Switch, onValueChange = { onAction(SettingsAction.SetScheduleEnabled(it)) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Use my sleep schedule", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                // The row handles the tap and announces it, so the switch itself takes none.
                Switch(checked = card.enabled, onCheckedChange = null)
            }
            TimeRow("Bedtime", card.bed, card.enabled, SETTINGS_SCHEDULE_BED_TAG) { picking = "bed" }
            TimeRow("Wake time", card.wake, card.enabled, SETTINGS_SCHEDULE_WAKE_TAG) { picking = "wake" }
            Text(
                if (card.enabled) {
                    "Your times are used to notice a night whose start was not captured, and to judge a night that is missing."
                } else {
                    "Off. Turn it on to change these times. The missed-night note still uses them."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            // Shown after a tap, away from the focus: announced, so a screen reader hears it where it is.
            card.saveError?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
    when (picking) {
        "bed" -> TimeDialog(card.bedMinutes, { onAction(SettingsAction.SetBedTime(it)) }) { picking = null }
        "wake" -> TimeDialog(card.wakeMinutes, { onAction(SettingsAction.SetWakeTime(it)) }) { picking = null }
    }
}

@Composable
private fun TimeRow(label: String, time: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .testTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$label $time" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(time, style = MaterialTheme.typography.titleMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(initialMinutes: Int, onPicked: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initialHour = initialMinutes / 60, initialMinute = initialMinutes % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onPicked(state.hour * 60 + state.minute)
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = { TimePicker(state) },
    )
}

private const val DISABLED_ALPHA = 0.5f
