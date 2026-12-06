package io.github.opencircuit.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.today.MeasureButtonUi
import io.github.opencircuit.app.today.TODAY_MEASURE_HR_TAG
import io.github.opencircuit.app.today.TODAY_MEASURE_SPO2_TAG
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodayUiState
import io.github.opencircuit.app.ui.OpenCircuitTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Today's hero at a 200% font: the two Measure buttons stay readable. Beside each other, each
 * button got half the card and wrapped its label over three lines in a near-circle; at a large
 * font they stack, each taking the card's width, so every label fits on at most two lines.
 */
@RunWith(AndroidJUnit4::class)
class HeroMeasureLargeTextTest {

    @get:Rule
    val compose = createComposeRule()

    private fun draw(state: TodayUiState, fontScale: Float) {
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = fontScale)) {
                OpenCircuitTheme { TodayScreen(state, onAction = {}) }
            }
        }
    }

    private fun lines(tag: String, label: String): Int {
        val node = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.first().lineCount
    }

    private val disabledHero = TodayUiState(
        loading = false,
        hrMeasure = MeasureButtonUi(label = "Measure heart rate", reason = "Connect the ring to measure"),
        spo2Measure = MeasureButtonUi(label = "Measure SpO₂", reason = "Connect the ring to measure"),
    )

    @Test
    fun bothMeasureButtonsReadOnAtMostTwoLinesAtTwoHundredPercentText() {
        draw(disabledHero, fontScale = 2f)

        compose.onNodeWithTag(TODAY_MEASURE_HR_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(TODAY_MEASURE_SPO2_TAG, useUnmergedTree = true).assertIsDisplayed()
        val heartRate = lines(TODAY_MEASURE_HR_TAG, "Measure heart rate")
        val spo2 = lines(TODAY_MEASURE_SPO2_TAG, "Measure SpO₂")
        assertTrue("Measure heart rate wraps over $heartRate lines", heartRate <= 2)
        assertTrue("Measure SpO₂ wraps over $spo2 lines", spo2 <= 2)
    }
}
