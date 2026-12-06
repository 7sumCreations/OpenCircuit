package io.github.opencircuit.app

import android.content.Context
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.data.RingAddress
import io.github.opencircuit.app.data.SharedPreferencesKeyValues
import io.github.opencircuit.app.demo.DemoRingLink
import io.github.opencircuit.app.onboarding.Destination
import io.github.opencircuit.app.sleep.SLEEP_HEADLINE_TAG
import io.github.opencircuit.app.sleep.SLEEP_HYPNOGRAM_TAG
import io.github.opencircuit.app.sleep.SLEEP_READOUT_HINT
import io.github.opencircuit.app.sleep.SLEEP_READOUT_TAG
import io.github.opencircuit.app.sleep.SLEEP_WINDOW_TAG
import io.github.opencircuit.app.today.TODAY_LIST_TAG
import io.github.opencircuit.app.today.TODAY_SLEEP_WINDOW_TAG
import io.github.opencircuit.app.today.TodayTile
import io.github.opencircuit.app.today.todayTileTag
import io.github.opencircuit.app.ui.tabTag
import io.github.opencircuit.store.BlobStore
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.open
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * The Sleep tab on a device, end to end through the real app — activity, container, the on-device
 * database, the ring session, the sync — with the debug build's demo ring, which stores its nights
 * on the launch's first sync: the bar reads Today, Sleep, Ring, Settings; the Sleep tab shows the
 * latest stored night with its in-bed range and a hypnogram whose block reads out when tapped; the
 * Today sleep tile shows the same range and opens that night; back from Sleep returns to Today.
 *
 * It also reads back what the demo ring leaves in the store after that first sync — how many nights
 * and how many of them the epoch archive still covers — and logs both under the tag `E13-U1`, so the
 * seeded-night plan for later edits rests on a measured number.
 */
@RunWith(AndroidJUnit4::class)
class SleepTabTracerOnDemoRingTest {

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
            // No complete sync recorded for the demo ring: the launch's link-up syncs its nights.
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

    private fun textOf(tag: String): String? =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    private fun waitForTag(tag: String, millis: Long) =
        compose.waitUntil(timeoutMillis = millis) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theBarHasFourTabsAndSleepShowsTheLatestDemoNightWithATappableHypnogram() {
        // The bar, in order, with Today selected on launch.
        for (tab in listOf(Destination.Today, Destination.Sleep, Destination.Ring, Destination.Settings)) compose.onNodeWithTag(tabTag(tab)).assertIsDisplayed()
        compose.onNodeWithTag(tabTag(Destination.Today)).assertIsSelected()

        compose.openTab(Destination.Sleep)
        compose.onNodeWithTag(tabTag(Destination.Sleep)).assertIsSelected()
        // The launch's sync stores the demo's nights; the tab shows the newest the moment one lands.
        waitForTag(SLEEP_HEADLINE_TAG, 90_000)
        waitForTag(SLEEP_HYPNOGRAM_TAG, 10_000)
        val window = textOf(SLEEP_WINDOW_TAG)
        assertTrue("an in-bed range like 22:45 → 05:47, was $window", window != null && Regex("""\d\d:\d\d → \d\d:\d\d""").matches(window))
        compose.onNodeWithText(SLEEP_READOUT_HINT).assertIsDisplayed()

        // A tap in the middle of the night reads a block out; the same tap again clears it.
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performTouchInput { click(Offset(width * 0.55f, height / 2f)) }
        compose.waitUntil(timeoutMillis = 5_000) { textOf(SLEEP_READOUT_TAG) != SLEEP_READOUT_HINT }
        assertTrue("a stage and a time range", Regex("""(Awake|REM|Light|Deep) · \d\d:\d\d – \d\d:\d\d · .+""").matches(textOf(SLEEP_READOUT_TAG).orEmpty()))
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performTouchInput { click(Offset(width * 0.55f, height / 2f)) }
        compose.waitUntil(timeoutMillis = 5_000) { textOf(SLEEP_READOUT_TAG) == SLEEP_READOUT_HINT }

        // Back from Sleep returns to Today.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(SLEEP_HEADLINE_TAG).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag(tabTag(Destination.Today)).assertIsSelected()
    }

    @Test
    fun theTodaySleepTileShowsBedToWakeAndOpensThatNightOnSleep() {
        val tile = todayTileTag(TodayTile.Metric.SLEEP)
        // The launch's sync stores the nights: wait for the Sleep tab to hold one, then go back to Today.
        compose.openTab(Destination.Sleep)
        waitForTag(SLEEP_HEADLINE_TAG, 90_000)
        compose.openTab(Destination.Today)
        // The tiles are a lazy grid: the sleep tile, last of eight, is composed only once scrolled to.
        compose.onNodeWithTag(TODAY_LIST_TAG).performScrollToNode(hasTestTag(tile))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithTag(TODAY_SLEEP_WINDOW_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val tileWindow = textOf(TODAY_SLEEP_WINDOW_TAG)
        assertTrue("bed → wake on the tile, was $tileWindow", tileWindow != null && Regex("""\d\d:\d\d → \d\d:\d\d""").matches(tileWindow))

        compose.onNodeWithTag(tile).performClick()
        compose.onNodeWithTag(tabTag(Destination.Sleep)).assertIsSelected()
        waitForTag(SLEEP_HEADLINE_TAG, 10_000)
        // The tile opened the very night it named.
        assertEquals(tileWindow, textOf(SLEEP_WINDOW_TAG))

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithTag(SLEEP_HEADLINE_TAG).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag(tabTag(Destination.Today)).assertIsSelected()
    }

    @Test
    fun measuresWhatTheDemoRingLeavesInTheStoreAfterItsFirstSync() {
        compose.openTab(Destination.Sleep)
        waitForTag(SLEEP_HEADLINE_TAG, 90_000)
        // The launch's sync is finished when the log says so; read the store then, from a second handle.
        compose.waitUntil(timeoutMillis = 90_000) { app.container.ringSessions.current.value?.sync?.state?.value?.syncing == false }
        runBlocking {
            val db = StoreFactory.open(app)
            try {
                val nights = SleepStore(db).recentSleepSummaries(100)
                val ringId = RingAddress.normalized(DemoRingLink.RING.address) ?: DemoRingLink.RING.address
                val archive = BlobStore(db).loadEpochArchive(ringId).records
                val covered = nights.count { n -> archive.any { r -> !r.date().isBefore(n.inBedStart) && r.date().isBefore(n.inBedEnd) } }
                Log.i("E13-U1", "nights stored=${nights.size} coveredByArchive=$covered archiveRecords=${archive.size}")
                assertTrue("the demo ring stored at least one night", nights.isNotEmpty())
            } finally {
                db.close()
            }
        }
    }
}
