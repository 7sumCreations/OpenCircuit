package io.github.opencircuit.app

import io.github.opencircuit.app.onboarding.OnboardingPages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Onboarding's Health Connect lines. The writer ships, so nothing promises it "in a later version";
 * and sending to Health Connect is a switch, OFF until the user turns it on in Settings, so nothing
 * says the data is written there as a matter of course, and the way in is the switch then the
 * card's Connect — no longer a card on the Ring screen.
 */
class OnboardingHealthConnectCopyTest {

    private val lines = OnboardingPages.all.flatMap { it.paragraphs }

    @Test
    fun noOnboardingLineSaysLaterVersion() {
        assertFalse(lines.any { it.contains("later version") }, "stale copy: $lines")
    }

    @Test
    fun noLinePromisesThatDataIsWrittenToHealthConnectByItself() {
        assertFalse(lines.any { it.contains("written only to Health Connect") }, "stale copy: $lines")
        val welcome = OnboardingPages.all.first().paragraphs.joinToString(" ")
        assertTrue("unless you turn" in welcome && "Settings" in welcome, "page 1 says it is opt-in: $welcome")
    }

    @Test
    fun permissionsPageNamesTheSwitchInSettingsThenTheConnectButton() {
        val page = OnboardingPages.all.first { it.title == "Permissions" }
        val health = page.paragraphs.filter { "Health Connect" in it }
        assertEquals(1, health.size, "one Health Connect line: $health")
        val line = health.single()
        assertTrue("Send to Health Connect" in line && "Settings" in line, line)
        assertTrue(line.indexOf("Send to Health Connect") < line.indexOf("Connect Health Connect"), "the switch first, then the card's button: $line")
        assertFalse("Ring screen" in line, "the card is no longer on the Ring screen: $line")
    }

    @Test
    fun welcomePageIntroducesTheTodayScreenAndOnlyWhatIsBuilt() {
        val welcome = OnboardingPages.all.first().paragraphs
        val today = welcome.single { it.startsWith("Today is your start screen") }
        for (word in listOf("heart rate", "blood oxygen", "readiness", "14", "30", "earlier days", "live heart rate")) {
            assertTrue(word in today, "Today line names '$word': $today")
        }
        assertTrue("Today is open" in today && "daytime" in today, "live heart rate is daytime and only while Today is open: $today")
        assertFalse(Regex("\\d+ ?(bpm|%)").containsMatchIn(today), "no health values in the copy: $today")
    }

    @Test
    fun welcomePageIntroducesTheSleepTabAndTheNewTodayAndSettingsControls() {
        val welcome = OnboardingPages.all.first().paragraphs
        val sleep = welcome.single { it.startsWith("The Sleep tab") }
        for (word in listOf("night", "stages", "Edit night", "nap", "rate")) {
            assertTrue(word in sleep, "Sleep line names '$word': $sleep")
        }
        val controls = welcome.single { "Measure heart rate" in it }
        for (word in listOf("Edit dashboard", "Appearance", "dark")) {
            assertTrue(word in controls, "controls line names '$word': $controls")
        }
        for (line in listOf(sleep, controls)) {
            assertFalse(Regex("\\d+ ?(bpm|%)").containsMatchIn(line), "no health values in the copy: $line")
        }
    }
}
