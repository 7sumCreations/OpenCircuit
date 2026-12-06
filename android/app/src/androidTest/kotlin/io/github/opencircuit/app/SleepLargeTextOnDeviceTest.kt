package io.github.opencircuit.app

import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.sleep.SLEEP_EDIT_SHEET_TAG
import io.github.opencircuit.app.sleep.SLEEP_HYPNOGRAM_TAG
import io.github.opencircuit.app.sleep.SLEEP_READOUT_HINT
import io.github.opencircuit.app.sleep.SLEEP_READOUT_TAG
import io.github.opencircuit.app.sleep.SleepDetail
import io.github.opencircuit.app.sleep.SleepEditSource
import io.github.opencircuit.app.sleep.SleepInput
import io.github.opencircuit.app.sleep.SleepNightInput
import io.github.opencircuit.app.sleep.SleepPresenter
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepSheetUi
import io.github.opencircuit.app.sleep.SleepStored
import io.github.opencircuit.app.sleep.SleepUiState
import io.github.opencircuit.app.sleep.sleepEditChipTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

/**
 * The Sleep tab on a device whose system font size is 200%: the edit sheet's date picker and the
 * time-picker dialog that follows it keep their buttons displayed and inside the screen, and the
 * hypnogram and its readout stay drawn. The size is the phone's own setting, set before the screen
 * opens and put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class SleepLargeTextOnDeviceTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private var fontScaleBefore = "1.0"

    private fun shell(command: String): String {
        val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes().decodeToString() }.trim()
    }

    /**
     * Polls until the setting is written AND the app's own configuration carries it (the change
     * reaches the app a moment after the setting), instead of sleeping a fixed time and hoping.
     */
    private fun waitForSystemFontScale(expected: Float) {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            val written = Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, 1f) == expected
            val applied = context.resources.configuration.fontScale == expected
            if (written && applied) return
            Thread.sleep(100)
        }
    }

    private val largeFont = object : ExternalResource() {
        override fun before() {
            fontScaleBefore = shell("settings get system font_scale").takeIf { it.toFloatOrNull() != null } ?: "1.0"
            shell("settings put system font_scale 2.0")
            waitForSystemFontScale(2f)
        }

        override fun after() {
            shell("settings put system font_scale 1.0")
            waitForSystemFontScale(1f)
        }
    }

    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(largeFont).around(compose)

    private val zone = ZoneOffset.UTC
    private fun at(text: String): Instant = Instant.parse(text)
    private val inBedStart = at("2026-12-05T22:45:00Z")
    private val onset = at("2026-12-05T23:04:00Z")
    private val wake = at("2026-12-06T05:39:00Z")

    private val night = SleepNightInput(
        night = at("2026-12-06T00:00:00Z"),
        inBedStart = inBedStart, inBedEnd = at("2026-12-06T05:47:00Z"), onset = onset, wake = wake,
        asleepMin = 395, deepMin = 90, lightMin = 200, remMin = 105, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 7,
        hypnogram = listOf(
            SleepSegment(inBedStart, onset, SleepStage.AWAKE),
            SleepSegment(onset, at("2026-12-06T01:00:00Z"), SleepStage.ASLEEP_CORE),
            SleepSegment(at("2026-12-06T01:00:00Z"), at("2026-12-06T03:00:00Z"), SleepStage.ASLEEP_DEEP),
            SleepSegment(at("2026-12-06T03:00:00Z"), wake, SleepStage.ASLEEP_REM),
        ),
        isEdited = false,
    )

    private val offered = SleepEditSource.Sheet(
        recordedOnset = onset, recordedWake = wake, dataCoverage = null,
        existingEdit = DateInterval(inBedStart, wake), base = SleepEditSource.Base.STORED_RECORDING,
    )

    private fun state(sheet: SleepSheetUi? = null): SleepUiState = SleepPresenter.present(
        SleepInput(SleepStored(night, night.night, detail = SleepDetail()), at("2026-12-06T08:30:00Z"), true, at("2026-12-06T09:00:00Z"), zone),
    ).copy(sheet = sheet)

    private fun show(ui: SleepUiState) {
        var scale = 0f
        compose.setContent {
            scale = LocalDensity.current.fontScale
            OpenCircuitTheme(dark = false) { SleepScreen(ui, onAction = {}) }
        }
        compose.waitForIdle()
        assertEquals("the phone's font size reached the app", 2f, scale, 0.01f)
    }

    /** The node is drawn and lies wholly inside the physical screen. */
    private fun assertOnScreen(label: String, node: SemanticsNodeInteraction) {
        node.assertIsDisplayed()
        val n = node.fetchSemanticsNode()
        val screen = context.resources.displayMetrics
        val left = n.positionOnScreen.x
        val top = n.positionOnScreen.y
        assertTrue("$label starts inside the screen: $left, $top", left >= 0f && top >= 0f)
        assertTrue(
            "$label ends inside the screen: ${left + n.size.width} x ${top + n.size.height} of ${screen.widthPixels} x ${screen.heightPixels}",
            left + n.size.width <= screen.widthPixels && top + n.size.height <= screen.heightPixels,
        )
    }

    private fun readout(): String? =
        compose.onNodeWithTag(SLEEP_READOUT_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    @Test
    fun theTimePickerDialogKeepsItsButtonsOnScreenAtTwoHundredPercentText() {
        show(state(SleepSheetUi.EditNight(night.night, offered, SleepEdit.Times(inBedStart, onset, wake), zone, healthOn = true)))

        compose.onNodeWithTag(SLEEP_EDIT_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithTag(sleepEditChipTag("wake")).performScrollTo().performClick()
        // The date picker first: its two buttons.
        assertOnScreen("the date picker's Next", compose.onNodeWithText("Next"))
        assertOnScreen("the date picker's Cancel", dialogCancel())
        compose.onNodeWithText("Next").performClick()

        // Then the time picker: its confirm and cancel buttons.
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("OK")).fetchSemanticsNodes().isNotEmpty() }
        assertOnScreen("the time picker's OK", compose.onNodeWithText("OK"))
        assertOnScreen("the time picker's Cancel", dialogCancel())
    }

    /** The picker dialog's Cancel: the edit sheet under it has a Cancel of its own. */
    private fun dialogCancel() = compose.onNode(hasText("Cancel") and !hasAnyAncestor(hasTestTag(SLEEP_EDIT_SHEET_TAG)))

    @Test
    fun theHypnogramAndItsReadoutStayDrawnAtTwoHundredPercentText() {
        show(state())

        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performScrollTo()
        assertOnScreen("the hypnogram", compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG))
        // The row names are drawn on the chart's canvas, so the readable text is the readout a tap fills.
        compose.onNodeWithText(SLEEP_READOUT_HINT).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_HYPNOGRAM_TAG).performTouchInput { click(Offset(width * 0.55f, height / 2f)) }
        compose.waitUntil(5_000) { readout() != SLEEP_READOUT_HINT }
        assertTrue("a stage and a time range, was ${readout()}", Regex("""(Awake|REM|Light|Deep) · \d\d:\d\d – \d\d:\d\d · .+""").matches(readout().orEmpty()))
        assertOnScreen("the readout", compose.onNodeWithTag(SLEEP_READOUT_TAG))
    }
}
