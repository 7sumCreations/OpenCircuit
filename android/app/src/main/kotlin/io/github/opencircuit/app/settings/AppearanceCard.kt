package io.github.opencircuit.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.data.Appearance

/** The tag of the Appearance card. */
const val SETTINGS_APPEARANCE_CARD_TAG = "settings.appearance"

/** The tag of one Appearance choice, by its saved word ("system", "light", "dark"). */
fun settingsAppearanceTag(choice: Appearance): String = "settings.appearance.${choice.word}"

/** What each choice says on its button. */
fun appearanceLabel(choice: Appearance): String = when (choice) {
    Appearance.SYSTEM -> "System"
    Appearance.LIGHT -> "Light"
    Appearance.DARK -> "Dark"
}

/**
 * Appearance: System (follows the phone), Light or Dark, as one row of buttons of which exactly one
 * is chosen. A tap applies at once, everywhere in the app.
 */
@Composable
internal fun AppearanceCard(chosen: Appearance, onAction: (SettingsAction) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(SETTINGS_APPEARANCE_CARD_TAG)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                Appearance.entries.forEachIndexed { i, choice ->
                    SegmentedButton(
                        selected = choice == chosen,
                        onClick = { onAction(SettingsAction.SetAppearance(choice)) },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = Appearance.entries.size),
                        modifier = Modifier.heightIn(min = 48.dp).testTag(settingsAppearanceTag(choice)),
                    ) { Text(appearanceLabel(choice)) }
                }
            }
            Text(
                "System follows your phone's dark setting. Light and Dark stay as you choose.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
