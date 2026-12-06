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
    val LIGHT: StageTones = StageTones(awake = 0xFFC2711F.toInt(), rem = 0xFF9C3FB0.toInt(), light = 0xFF1E8579.toInt(), deep = 0xFF2B3A8F.toInt())
    val DARK: StageTones = StageTones(awake = 0xFFE08A3C.toInt(), rem = 0xFFE08AD8.toInt(), light = 0xFF3FC0B0.toInt(), deep = 0xFF5B6CFF.toInt())
}
