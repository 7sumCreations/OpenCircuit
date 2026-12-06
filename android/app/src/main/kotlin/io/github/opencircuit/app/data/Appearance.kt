package io.github.opencircuit.app.data

/**
 * How the app is drawn: [SYSTEM] follows the phone's dark setting, [LIGHT] and [DARK] ignore it.
 * [word] is what is saved (`appearance.v1`), so it never changes between releases.
 */
enum class Appearance(val word: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    /** Whether the app draws dark when the phone's own setting is [systemDark]. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** The choice a saved [word] names; null, a word this build does not know or any other value reads as [SYSTEM]. */
        fun of(word: String?): Appearance = entries.firstOrNull { it.word == word } ?: SYSTEM
    }
}
