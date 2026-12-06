package io.github.opencircuit.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.data.RingAddress
import io.github.opencircuit.app.data.SharedPreferencesKeyValues
import io.github.opencircuit.app.demo.DemoRingLink
import io.github.opencircuit.app.onboarding.Destination
import io.github.opencircuit.app.sleep.SLEEP_EDIT_ERROR_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_SAVE_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_SHEET_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_TAG
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.sleepEditChipTag
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * An edit of the newest night the debug build's demo ring stores, end to end through the real app:
 * the Sleep tab opens its edit sheet, the wake time is moved by typing a new minute, Save closes
 * the sheet, and the night then carries its Edited tag. Nothing leaves the device: the Send to
 * Health Connect switch is off on a fresh install, so the edit is queued, not written.
 */
@RunWith(AndroidJUnit4::class)
class SleepEditOnDemoRingTest {

    private val app: OpenCircuitApp
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OpenCircuitApp

    @get:Rule(order = 0)
    val rememberedDemoRing = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app.container.ringSessions.stopReconnecting() }
            check(app.container.appPrefs.setOnboardingCompleted()) { "could not record that onboarding was done" }
            check(app.container.rememberedRings.save(DemoRingLink.RING)) { "could not remember the demo ring" }
            disconnectAfterSyncWas = app.container.appPrefs.disconnectAfterSync
            check(app.container.appPrefs.setDisconnectAfterSync(false)) { "could not turn the switch off" }
            val prefs = SharedPreferencesKeyValues(app.getSharedPreferences("opencircuit", Context.MODE_PRIVATE))
            check(prefs.remove("sync.lastComplete.v1/${RingAddress.normalized(DemoRingLink.RING.address)}")) { "could not clear the last sync" }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private var disconnectAfterSyncWas = true

    @After
    fun stopTheSession() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app.container.ringSessions.stopReconnecting() }
        check(app.container.appPrefs.setDisconnectAfterSync(disconnectAfterSyncWas)) { "could not restore the switch" }
    }

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun movingTheWakeTimeOfTheNewestDemoNightSavesAndTagsItEdited() {
        compose.openTab(Destination.Sleep)
        compose.waitUntil(timeoutMillis = 90_000) { count(SLEEP_HEADLINE_TAG) > 0 }

        compose.onNodeWithTag(SLEEP_EDIT_TAG).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { count(SLEEP_EDIT_SHEET_TAG) > 0 }

        // The wake chip reads like "Sun, Dec 6 · 05:39": move the wake an hour earlier (staying on the same day).
        val shown = compose.onNodeWithTag(sleepEditChipTag("wake")).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        val hour = shown.substringAfterLast("· ").take(2).toInt()
        assertTrue("a wake after 01:00 so one hour earlier is the same day: $shown", hour >= 2)
        val earlier = hour - 1
        compose.onNodeWithTag(sleepEditChipTag("wake")).performClick()
        compose.onNodeWithText("Next").performClick()
        // The dial offers every hour as a node of its own: pick the hour before the one shown.
        compose.onNode(hasContentDescription("$earlier hours")).performClick()
        compose.onNodeWithText("OK").performClick()

        compose.onNodeWithTag(SLEEP_EDIT_SAVE_TAG).performClick()
        compose.waitUntil(timeoutMillis = 15_000) { count(SLEEP_EDIT_SHEET_TAG) == 0 || count(SLEEP_EDIT_ERROR_TAG) > 0 }
        assertTrue("the save was refused instead of stored", count(SLEEP_EDIT_ERROR_TAG) == 0)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Edited")).fetchSemanticsNodes().isNotEmpty() }
    }
}
