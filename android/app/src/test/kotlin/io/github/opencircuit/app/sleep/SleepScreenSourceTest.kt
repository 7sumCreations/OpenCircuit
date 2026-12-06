package io.github.opencircuit.app.sleep

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Two accessibility rules of the Sleep screen's Compose code, which never runs on the JVM, checked
 * on the source: the stage legend's small text uses the text-grade ink (the outline colour is just
 * under 4.5:1 on the card in the light theme), and the rating dots form one group with its own name.
 */
class SleepScreenSourceTest {

    private val screen = File("src/main/kotlin/io/github/opencircuit/app/sleep/SleepScreen.kt").readText()

    @Test
    fun theStageLegendTextIsNotDrawnInTheOutlineColour() {
        assertFalse(Regex("""labelSmall, color = outline\)""").containsMatchIn(screen), "outline is for lines, not for text")
        assertTrue("labelSmall, color = legendInk)" in screen)
    }

    @Test
    fun theRatingDotsAreOneGroupWithAName() {
        assertTrue(
            Regex("""selectableGroup\(\)\s*\.semantics \{ contentDescription = "How did you sleep""").containsMatchIn(screen),
            "a screen reader names the group the dots belong to",
        )
    }
}
