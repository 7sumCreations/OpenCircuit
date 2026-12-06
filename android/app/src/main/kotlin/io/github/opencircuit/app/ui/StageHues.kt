package io.github.opencircuit.app.ui

/** The four sleep stages' colours in one mode, ARGB. */
data class StageTones(val awake: Int, val rem: Int, val light: Int, val deep: Int) {
    val all: List<Pair<String, Int>> get() = listOf("awake" to awake, "REM" to rem, "light" to light, "deep" to deep)
}

/**
 * The sleep stages' hues, light and dark: awake orange, REM purple, light teal, deep indigo. Each
 * is held to 3:1 on every surface and to a clear perceptual gap from the others by
 * `StageHuesContrastTest`; every chart row and legend entry also carries its stage's name.
 */
object StageHues {
    val LIGHT: StageTones = StageTones(awake = 0xFFC27405.toInt(), rem = 0xFF684182.toInt(), light = 0xFF11957C.toInt(), deep = 0xFF2D6FBE.toInt())
    val DARK: StageTones = StageTones(awake = 0xFFC87A15.toInt(), rem = 0xFF8861A4.toInt(), light = 0xFF079279.toInt(), deep = 0xFF3186E9.toInt())
}
