package io.github.opencircuit.app.settings

import io.github.opencircuit.app.data.AppPrefs
import io.github.opencircuit.app.data.Appearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The appearance as the app holds it: what Settings edits and the theme reads. It starts from the
 * saved choice and a change shows only once it is saved, so what is on screen is what the next
 * launch will read. Appearance is a preference, not data: a saved change writes no diagnostics line.
 */
class AppearanceStore(
    private val prefs: AppPrefs,
    private val log: (String) -> Unit,
) {
    private val current = MutableStateFlow(prefs.appearance)

    /** The appearance as it is now. */
    val appearance: StateFlow<Appearance> = current.asStateFlow()

    /** Chooses [choice]; false when it could not be saved (the appearance then stays as it was). */
    fun set(choice: Appearance): Boolean {
        if (choice == current.value) return true
        if (!prefs.setAppearance(choice)) {
            log("Could not save the appearance")
            return false
        }
        current.value = choice
        return true
    }
}
