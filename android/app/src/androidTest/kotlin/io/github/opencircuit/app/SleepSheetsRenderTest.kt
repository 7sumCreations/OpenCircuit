package io.github.opencircuit.app

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.opencircuit.app.sleep.NapInput
import io.github.opencircuit.app.sleep.SLEEP_EDIT_CANCEL_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_ERROR_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_FOOTER_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_SAVE_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_SHEET_TAG
import io.github.opencircuit.app.sleep.SLEEP_EDIT_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_ADD_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_CANCEL_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_ERROR_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_FOOTER_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_SAVE_TAG
import io.github.opencircuit.app.sleep.SLEEP_NAP_SHEET_TAG
import io.github.opencircuit.app.sleep.SLEEP_RATING_TAG
import io.github.opencircuit.app.sleep.SleepAction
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
import io.github.opencircuit.app.sleep.sleepNapChipTag
import io.github.opencircuit.app.sleep.sleepNapRowTag
import io.github.opencircuit.app.sleep.sleepRatingTag
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

/**
 * The edit-night sheet, the nap sheets and the rating dots drawn from hand-built states and read
 * back by their text and semantics, in light and in dark: what each says, which footer it shows
 * for the Health Connect switch, that Save is off until the window is valid with the reason in
 * words directly under the pickers, and that every rating dot is a 48 dp target a screen reader
 * calls "N of 9". Every tap is read back as the action it sends.
 */
@RunWith(AndroidJUnit4::class)
class SleepSheetsRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun at(text: String): Instant = Instant.parse(text)

    private val zone = ZoneOffset.UTC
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
        ),
        isEdited = false,
    )

    private val napA = NapInput(at("2026-12-06T10:15:00Z"), at("2026-12-06T10:50:00Z"), 35, manuallyAdded = true, edited = false)

    private fun state(sheet: SleepSheetUi? = null, naps: List<NapInput> = listOf(napA), n: SleepNightInput = night): SleepUiState =
        SleepPresenter.present(
            SleepInput(
                SleepStored(n, n.night, detail = SleepDetail(naps = naps)), at("2026-12-06T08:30:00Z"), true, at("2026-12-06T09:00:00Z"), zone,
            ),
        ).copy(sheet = sheet)

    private val offered = SleepEditSource.Sheet(
        recordedOnset = onset, recordedWake = wake, dataCoverage = null,
        existingEdit = DateInterval(inBedStart, wake), base = SleepEditSource.Base.STORED_RECORDING,
    )

    private fun editSheet(times: SleepEdit.Times = SleepEdit.Times(inBedStart, onset, wake), healthOn: Boolean = true, error: String? = null) =
        SleepSheetUi.EditNight(night.night, offered, times, zone, error = error, healthOn = healthOn)

    private fun napSheet(start: String, end: String, editing: Instant? = null, healthOn: Boolean = true) = SleepSheetUi.Nap(
        editing = editing, initialStart = at(start), initialEnd = at(end), zone = zone,
        night = DateInterval(night.inBedStart, night.inBedEnd), otherNaps = emptyList(), now = at("2026-12-06T15:00:00Z"), healthOn = healthOn,
    )

    private fun show(dark: Boolean, ui: SleepUiState, actions: MutableList<SleepAction> = mutableListOf()) =
        compose.setContent { OpenCircuitTheme(dark = dark) { SleepScreen(ui, onAction = { actions += it }) } }

    // --- the night card's buttons ---

    @Test
    fun editNightAndAddANapSendTheirActionsAndANapRowOpensThatNap() {
        val actions = mutableListOf<SleepAction>()
        show(dark = false, state(), actions)

        compose.onNodeWithTag(SLEEP_EDIT_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(SLEEP_NAP_ADD_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(sleepNapRowTag(0)).performScrollTo().performClick()

        assertEquals(listOf(SleepAction.OpenEditNight, SleepAction.OpenAddNap, SleepAction.OpenEditNap(napA.key)), actions)
    }

    // --- the edit-night sheet ---

    private fun editSheetShows(dark: Boolean) {
        val actions = mutableListOf<SleepAction>()
        show(dark, state(editSheet()), actions)

        compose.onNodeWithTag(SLEEP_EDIT_SHEET_TAG).assertIsDisplayed()
        // The card's own button reads "Edit night" too: the title is the one inside the sheet.
        compose.onNode(hasText("Edit night") and hasAnyAncestor(hasTestTag(SLEEP_EDIT_SHEET_TAG))).assertIsDisplayed()
        for (field in listOf("bed", "onset", "wake")) compose.onNodeWithTag(sleepEditChipTag(field)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Sat, Dec 5 · 22:45").assertIsDisplayed()
        compose.onNodeWithText("Sat, Dec 5 · 23:04").assertIsDisplayed()
        compose.onNodeWithText("Sun, Dec 6 · 05:39").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_EDIT_ERROR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SLEEP_EDIT_FOOTER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Saving replaces this night in Health Connect.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_EDIT_SAVE_TAG).assertIsEnabled().performClick()

        assertEquals(listOf<SleepAction>(SleepAction.SaveNight(SleepEdit.Times(inBedStart, onset, wake))), actions)
    }

    @Test
    fun theEditSheetShowsItsPickersAndFooterInLight() = editSheetShows(dark = false)

    @Test
    fun theEditSheetShowsItsPickersAndFooterInDark() = editSheetShows(dark = true)

    @Test
    fun withTheSwitchOffTheEditSheetSaysTheEditIsQueued() {
        show(dark = false, state(editSheet(healthOn = false)))

        compose.onNodeWithText("Health Connect is off; this edit is queued and is written when you turn it on.").assertIsDisplayed()
    }

    private fun invalidEditShows(dark: Boolean) {
        // Fell asleep a quarter of an hour before getting into bed.
        show(dark, state(editSheet(SleepEdit.Times(inBedStart, inBedStart.minusSeconds(900), wake))))

        compose.onNodeWithTag(SLEEP_EDIT_ERROR_TAG).assertIsDisplayed()
        compose.onNodeWithText("Fell asleep can't be before In bed.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_EDIT_SAVE_TAG).assertIsNotEnabled()
    }

    @Test
    fun anInvalidEditSaysWhyAndSaveStaysOffInLight() = invalidEditShows(dark = false)

    @Test
    fun anInvalidEditSaysWhyAndSaveStaysOffInDark() = invalidEditShows(dark = true)

    @Test
    fun aSentenceFromTheLastSaveShowsAndCancelClosesTheSheet() {
        val actions = mutableListOf<SleepAction>()
        show(dark = false, state(editSheet(error = "The edit could not be saved. Nothing was changed.")), actions)

        compose.onNodeWithText("The edit could not be saved. Nothing was changed.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_EDIT_CANCEL_TAG).performClick()
        assertEquals(listOf<SleepAction>(SleepAction.CloseSheet), actions)
    }

    // --- the nap sheets ---

    private fun addNapShows(dark: Boolean) {
        val actions = mutableListOf<SleepAction>()
        show(dark, state(napSheet("2026-12-06T14:00:00Z", "2026-12-06T14:35:00Z")), actions)

        compose.onNodeWithTag(SLEEP_NAP_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("Add nap").assertIsDisplayed()
        compose.onNodeWithTag(sleepNapChipTag("start")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(sleepNapChipTag("end")).assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NAP_FOOTER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Adding a nap records it as sleep in Health Connect.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NAP_ERROR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SLEEP_NAP_SAVE_TAG).assertIsEnabled().performClick()

        assertEquals(listOf<SleepAction>(SleepAction.SaveNap(at("2026-12-06T14:00:00Z"), at("2026-12-06T14:35:00Z"))), actions)
    }

    @Test
    fun addNapShowsItsFooterInLight() = addNapShows(dark = false)

    @Test
    fun addNapShowsItsFooterInDark() = addNapShows(dark = true)

    @Test
    fun editNapSaysEditingReplacesTheNap() {
        show(dark = false, state(napSheet("2026-12-06T10:15:00Z", "2026-12-06T10:50:00Z", editing = napA.key)))
        compose.onNodeWithText("Edit nap").assertIsDisplayed()
        compose.onNodeWithText("Editing replaces this nap in Health Connect.").assertIsDisplayed()
    }

    @Test
    fun withTheSwitchOffANapSheetSaysItStaysInOpenCircuit() {
        show(dark = false, state(napSheet("2026-12-06T14:00:00Z", "2026-12-06T14:35:00Z", healthOn = false)))
        compose.onNodeWithText("Health Connect is off; this nap stays in OpenCircuit until you turn it on.").assertIsDisplayed()
    }

    @Test
    fun aNapUnderFifteenMinutesSaysSoAndSaveStaysOff() {
        show(dark = false, state(napSheet("2026-12-06T10:15:00Z", "2026-12-06T10:20:00Z", editing = napA.key)))

        compose.onNodeWithText("A nap must be at least 15 minutes.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NAP_SAVE_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(SLEEP_NAP_CANCEL_TAG).assertIsDisplayed()
    }

    @Test
    fun aNapOverlappingTheNightSaysSoAndSaveStaysOff() {
        show(dark = false, state(napSheet("2026-12-06T04:00:00Z", "2026-12-06T04:45:00Z")))

        compose.onNodeWithText("A nap can't overlap your main sleep.").assertIsDisplayed()
        compose.onNodeWithTag(SLEEP_NAP_SAVE_TAG).assertIsNotEnabled()
    }

    // --- the rating dots ---

    private fun ratingShows(dark: Boolean) {
        val actions = mutableListOf<SleepAction>()
        show(dark, state(), actions)

        compose.onNodeWithTag(SLEEP_RATING_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("How did you sleep?").assertIsDisplayed()
        for (n in 1..9) {
            compose.onNodeWithTag(sleepRatingTag(n)).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        compose.onNode(hasContentDescription("7 of 9, your rating")).assertIsDisplayed()
        compose.onNode(hasContentDescription("8 of 9")).assertIsDisplayed()
        compose.onNodeWithTag(sleepRatingTag(5)).performClick()

        assertEquals(listOf<SleepAction>(SleepAction.Rate(5)), actions)
    }

    @Test
    fun nineRatingDotsEachAtLeast48dpAreReadAsNOfNineInLight() = ratingShows(dark = false)

    @Test
    fun nineRatingDotsEachAtLeast48dpAreReadAsNOfNineInDark() = ratingShows(dark = true)

    @Test
    fun anUnratedNightNamesNoDotAsTheRating() {
        show(dark = false, state(n = night.copy(feelScore = 0)))

        compose.onNodeWithTag(SLEEP_RATING_TAG).performScrollTo().assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasContentDescription("your rating", substring = true)).fetchSemanticsNodes().isEmpty())
    }
}
