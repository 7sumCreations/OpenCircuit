package io.github.opencircuit.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.today.ReadingUi
import io.github.opencircuit.app.today.TODAY_LIVE_HEART_TAG
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodayUiState
import io.github.opencircuit.app.ui.OpenCircuitTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The hero's heart on the screen: drawn while heart rate is live (with or without a number, and when
 * motion is reduced), absent when it is not live, and never announced by a screen reader. The beat
 * itself is the pure rule's, tested on the JVM; nothing here starts the endless animation.
 */
@RunWith(AndroidJUnit4::class)
class HeroHeartRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun hero(live: Boolean, value: String? = "72") = TodayUiState(
        loading = false,
        heartRateLive = live,
        heartRate = ReadingUi(label = "Heart rate", value = value, unit = "bpm", note = if (live) "Live now" else "as of 14:02"),
    )

    private fun draw(state: TodayUiState, dark: Boolean = false) {
        compose.setContent { OpenCircuitTheme(dark = dark) { TodayScreen(state = state, onAction = {}, animate = false) } }
    }

    @Test
    fun theHeartIsDrawnWhileHeartRateIsLive() {
        draw(hero(live = true))
        compose.onNodeWithTag(TODAY_LIVE_HEART_TAG).assertIsDisplayed()
    }

    @Test
    fun theHeartIsDrawnInDarkToo() {
        draw(hero(live = true), dark = true)
        compose.onNodeWithTag(TODAY_LIVE_HEART_TAG).assertIsDisplayed()
    }

    @Test
    fun theHeartIsDrawnStillWithNoNumberYet() {
        draw(hero(live = true, value = null))
        compose.onNodeWithTag(TODAY_LIVE_HEART_TAG).assertIsDisplayed()
    }

    @Test
    fun noHeartWhenHeartRateIsNotLive() {
        draw(hero(live = false))
        assertEquals(0, compose.onAllNodesWithTag(TODAY_LIVE_HEART_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun theHeartSaysNothingToAScreenReader() {
        draw(hero(live = true))
        val config = compose.onNodeWithTag(TODAY_LIVE_HEART_TAG).fetchSemanticsNode().config
        assertFalse("no description", SemanticsProperties.ContentDescription in config)
        assertFalse("no text", SemanticsProperties.Text in config)
    }
}
