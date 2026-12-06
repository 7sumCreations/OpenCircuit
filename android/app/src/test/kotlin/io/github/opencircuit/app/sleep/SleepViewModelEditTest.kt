package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.SleepEdit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Sleep tab's edit sheet as a state machine over a scripted editor: it opens on the night
 * shown, starts from that night's times, closes when the save stored something or changed nothing,
 * stays open with a sentence when the rules or the store refused, cannot be saved twice at once,
 * and does not outlive the night it was opened for.
 */
class SleepViewModelEditTest {

    private val epoch: Instant = Instant.parse("2026-12-06T09:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC

    private fun nightOn(day: String): SleepNightInput {
        val key = LocalDate.parse(day).atStartOfDay(utc).toInstant()
        return SleepNightInput(
            night = key,
            inBedStart = key.minusSeconds(3_600), inBedEnd = key.plusSeconds(20_000),
            onset = key.minusSeconds(2_400), wake = key.plusSeconds(19_000),
            asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
            efficiency = 0.9, sleepScore = 78, stressScore = 20, feelScore = 0,
            hypnogram = emptyList(), isEdited = false,
        )
    }

    private class Source(var stored: SleepStored) : SleepSource {
        val revisions = MutableStateFlow(0L)
        override fun revisions(): Flow<Long> = revisions
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = stored
    }

    /** An editor that answers as scripted and notes every call. */
    private class Editor(val sheet: SleepEditSource.Sheet?) : SleepEditing {
        var save: NightSave = NightSave.Saved(queuedForHealth = false, base = SleepEditSource.Base.STORED_RECORDING)
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        val opened = mutableListOf<Instant>()
        val saved = mutableListOf<SleepEdit.Times>()
        override suspend fun openNight(night: Instant, zone: ZoneId): SleepEditSource.Sheet? {
            opened += night
            return sheet
        }

        override suspend fun saveNight(night: Instant, times: SleepEdit.Times, opened: SleepEditSource.Sheet, zone: ZoneId): NightSave {
            saved += times
            gate?.await()
            return save
        }

        override suspend fun addNap(start: Instant, end: Instant, zone: ZoneId): NapSave = error("not used here")
        override suspend fun editNap(originalStart: Instant, start: Instant, end: Instant, zone: ZoneId): NapSave = error("not used here")
        override suspend fun rate(night: Instant, score: Int, zone: ZoneId): Boolean = error("not used here")
    }

    private val shown = nightOn("2026-12-06")
    private val offered = SleepEditSource.Sheet(
        recordedOnset = shown.onset, recordedWake = shown.wake, dataCoverage = null,
        existingEdit = DateInterval(shown.inBedStart, shown.wake), base = SleepEditSource.Base.STORED_RECORDING,
    )

    private fun TestScope.open(editor: SleepEditing?): SleepViewModel {
        val vm = SleepViewModel(
            source = Source(SleepStored(shown, shown.night)),
            session = MutableStateFlow(TodaySession(logLoaded = true)),
            scope = backgroundScope,
            wallClock = { epoch },
            zone = { utc },
            saved = SavedStateHandle(),
            noticeContext = kotlin.coroutines.EmptyCoroutineContext,
            editing = editor,
        )
        runCurrent()
        return vm
    }

    @Test
    fun openingTheEditSheetStartsFromTheTimesTheNightShowsAndTheLimitsItWasOffered() = runTest {
        val editor = Editor(offered)
        val vm = open(editor)

        vm.onAction(SleepAction.OpenEditNight)
        runCurrent()

        val sheet = assertIs<SleepSheetUi.EditNight>(vm.uiState.value.sheet)
        assertEquals(listOf(shown.night), editor.opened)
        assertEquals(SleepEdit.Times(shown.inBedStart, shown.onset, shown.wake), sheet.initial)
        assertEquals(offered, sheet.opened)
        assertNull(sheet.error)
    }

    @Test
    fun theEditSheetRemembersWhetherTheHealthConnectSwitchWasOnWhenItOpened() = runTest {
        for (on in listOf(true, false)) {
            val vm = SleepViewModel(
                source = Source(SleepStored(shown, shown.night)),
                session = MutableStateFlow(TodaySession(logLoaded = true)),
                scope = backgroundScope,
                wallClock = { epoch },
                zone = { utc },
                saved = SavedStateHandle(),
                noticeContext = kotlin.coroutines.EmptyCoroutineContext,
                editing = Editor(offered),
                healthSwitchOn = { on },
            )
            runCurrent()

            vm.onAction(SleepAction.OpenEditNight)
            runCurrent()

            assertEquals(on, assertIs<SleepSheetUi.EditNight>(vm.uiState.value.sheet).healthOn)
        }
    }

    @Test
    fun aNightWithNoSheetOpensNothingAndWithNoEditorTheEditIsNotOffered() = runTest {
        val none = open(Editor(null))
        none.onAction(SleepAction.OpenEditNight)
        runCurrent()
        assertNull(none.uiState.value.sheet)

        val unwired = open(null)
        unwired.onAction(SleepAction.OpenEditNight)
        runCurrent()
        assertNull(unwired.uiState.value.sheet)
    }

    @Test
    fun aSaveThatStoredSomethingOrChangedNothingClosesTheSheet() = runTest {
        for (outcome in listOf(NightSave.Saved(true, SleepEditSource.Base.ARCHIVE), NightSave.Unchanged, NightSave.NoNight)) {
            val editor = Editor(offered).apply { save = outcome }
            val vm = open(editor)
            vm.onAction(SleepAction.OpenEditNight)
            runCurrent()
            val times = SleepEdit.Times(shown.inBedStart, shown.onset, shown.wake.plusSeconds(1_800))

            vm.onAction(SleepAction.SaveNight(times))
            runCurrent()

            assertEquals(listOf(times), editor.saved, "the save carries the chosen times: $outcome")
            assertNull(vm.uiState.value.sheet, "closed after $outcome")
        }
    }

    @Test
    fun aSaveTheRulesOrTheStoreRefusedKeepsTheSheetOpenWithASentence() = runTest {
        val editor = Editor(offered).apply { save = NightSave.Rejected(SleepEdit.Invalid.EndAfterLatest) }
        val vm = open(editor)
        vm.onAction(SleepAction.OpenEditNight)
        runCurrent()

        vm.onAction(SleepAction.SaveNight(SleepEdit.Times(shown.inBedStart, shown.onset, shown.wake)))
        runCurrent()

        val refused = assertIs<SleepSheetUi.EditNight>(vm.uiState.value.sheet)
        assertTrue(assertNotNull(refused.error).startsWith("Wake time can't be later than"), refused.error)
        assertEquals(false, refused.saving)

        editor.save = NightSave.Failed("SQLiteException")
        vm.onAction(SleepAction.SaveNight(SleepEdit.Times(shown.inBedStart, shown.onset, shown.wake)))
        runCurrent()
        val failed = assertIs<SleepSheetUi.EditNight>(vm.uiState.value.sheet)
        assertEquals("The edit could not be saved. Nothing was changed.", failed.error)
    }

    @Test
    fun aSecondSaveTapWhileTheFirstIsRunningIsIgnored() = runTest {
        val editor = Editor(offered).apply { gate = kotlinx.coroutines.CompletableDeferred() }
        val vm = open(editor)
        vm.onAction(SleepAction.OpenEditNight)
        runCurrent()
        val times = SleepEdit.Times(shown.inBedStart, shown.onset, shown.wake.plusSeconds(1_800))

        vm.onAction(SleepAction.SaveNight(times))
        runCurrent()
        assertEquals(true, assertIs<SleepSheetUi.EditNight>(vm.uiState.value.sheet).saving)
        vm.onAction(SleepAction.SaveNight(times))
        runCurrent()
        assertEquals(1, editor.saved.size, "one save in flight, never two")

        editor.gate!!.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.value.sheet)
    }

    @Test
    fun closingTheSheetOrMovingToAnotherNightDropsItWithoutSaving() = runTest {
        val editor = Editor(offered)
        val vm = open(editor)
        vm.onAction(SleepAction.OpenEditNight)
        runCurrent()
        vm.onAction(SleepAction.CloseSheet)
        runCurrent()
        assertNull(vm.uiState.value.sheet)

        vm.onAction(SleepAction.OpenEditNight)
        runCurrent()
        vm.onAction(SleepAction.SelectNight(LocalDate.parse("2026-12-03")))
        runCurrent()
        assertNull(vm.uiState.value.sheet, "a sheet for one night never stays over another")
        assertEquals(emptyList(), editor.saved)
    }
}
