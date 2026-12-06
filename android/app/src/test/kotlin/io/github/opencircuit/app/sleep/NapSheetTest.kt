package io.github.opencircuit.app.sleep

import androidx.lifecycle.SavedStateHandle
import io.github.opencircuit.app.HealthWorld
import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.healthWorld
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.health.RecordType
import io.github.opencircuit.health.SleepSession
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.NapEdit
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Adding and editing a nap from the Sleep tab. The sheet opens on the day shown with a window it can
 * be saved from, judged against that day's night and the day's other naps (the nap being edited is
 * not its own neighbour); a nap the store refuses says so in words. Followed to the end through the
 * real store and a Health Connect that enforces the platform's rules: an added nap arrives as one
 * session titled "Nap", an edited nap REPLACES it (the fake holds one session, never two), and with
 * the switch off nothing reaches Health Connect and the nap waits.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NapSheetTest {

    private val utc: ZoneId = ZoneOffset.UTC

    // --- the sheet, over a scripted editor ---

    private val now: Instant = Instant.parse("2026-12-06T15:20:30Z")
    private val shownKey: Instant = Instant.parse("2026-12-06T00:00:00Z")

    private val night = SleepNightInput(
        night = shownKey,
        inBedStart = Instant.parse("2026-12-05T22:45:00Z"), inBedEnd = Instant.parse("2026-12-06T05:47:00Z"),
        onset = Instant.parse("2026-12-05T23:04:00Z"), wake = Instant.parse("2026-12-06T05:39:00Z"),
        asleepMin = 373, deepMin = 90, lightMin = 200, remMin = 83, awakeMin = 49,
        efficiency = 0.88, sleepScore = 78, stressScore = 24, feelScore = 0,
        hypnogram = emptyList(), isEdited = false,
    )
    private val napA = NapInput(Instant.parse("2026-12-06T10:15:00Z"), Instant.parse("2026-12-06T10:50:00Z"), 35, manuallyAdded = true, edited = false)
    private val napB = NapInput(
        Instant.parse("2026-12-06T13:35:00Z"), Instant.parse("2026-12-06T14:05:00Z"), 30, manuallyAdded = false, edited = true,
        key = Instant.parse("2026-12-06T13:30:00Z"),
    )

    private class Source(var stored: SleepStored) : SleepSource {
        override fun revisions(): Flow<Long> = MutableStateFlow(0L)
        override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = stored
    }

    private class Editor : SleepEditing {
        var nap: NapSave = NapSave.Saved(queuedForHealth = false)
        val added = mutableListOf<Pair<Instant, Instant>>()
        val edited = mutableListOf<Triple<Instant, Instant, Instant>>()
        override suspend fun openNight(night: Instant, zone: ZoneId): SleepEditSource.Sheet? = null
        override suspend fun saveNight(night: Instant, times: SleepEdit.Times, opened: SleepEditSource.Sheet, zone: ZoneId): NightSave = error("not used")
        override suspend fun addNap(start: Instant, end: Instant, zone: ZoneId): NapSave {
            added += start to end
            return nap
        }

        override suspend fun editNap(originalStart: Instant, start: Instant, end: Instant, zone: ZoneId): NapSave {
            edited += Triple(originalStart, start, end)
            return nap
        }

        override suspend fun rate(night: Instant, score: Int, zone: ZoneId): Boolean = error("not used")
    }

    private fun TestScope.open(editor: Editor, shown: SleepNightInput = night, healthOn: Boolean = true): SleepViewModel {
        val stored = SleepStored(shown, shown.night, detail = SleepDetail(naps = listOf(napA, napB)))
        val vm = SleepViewModel(
            source = Source(stored),
            session = MutableStateFlow(TodaySession(logLoaded = true)),
            scope = backgroundScope,
            wallClock = { now },
            zone = { utc },
            saved = SavedStateHandle(),
            noticeContext = kotlin.coroutines.EmptyCoroutineContext,
            editing = editor,
            healthSwitchOn = { healthOn },
        )
        runCurrent()
        return vm
    }

    @Test
    fun theNapRowsCarryTheKeysTheStoreKnowsThemBy() = runTest {
        val vm = open(Editor())
        assertEquals(listOf(napA.key, napB.key), vm.uiState.value.night!!.naps.keys)
    }

    @Test
    fun addingOnTodayStartsThirtyFiveMinutesBeforeNowAndJudgesAgainstTheNightAndTheOtherNaps() = runTest {
        val vm = open(Editor())

        vm.onAction(SleepAction.OpenAddNap)
        runCurrent()

        val sheet = assertIs<SleepSheetUi.Nap>(vm.uiState.value.sheet)
        assertNull(sheet.editing)
        assertEquals(Instant.parse("2026-12-06T15:20:00Z"), sheet.initialEnd, "now, to the minute")
        assertEquals(Instant.parse("2026-12-06T14:45:00Z"), sheet.initialStart)
        assertEquals(DateInterval(night.inBedStart, night.inBedEnd), sheet.night)
        assertEquals(listOf(DateInterval(napA.start, napA.end), DateInterval(napB.start, napB.end)), sheet.otherNaps)
        assertEquals(true, sheet.healthOn)
    }

    @Test
    fun addingOnAnEarlierDayStartsInTheMiddayOfThatDay() = runTest {
        val earlier = night.copy(
            night = Instant.parse("2026-12-03T00:00:00Z"),
            inBedStart = Instant.parse("2026-12-02T22:45:00Z"), inBedEnd = Instant.parse("2026-12-03T05:47:00Z"),
        )
        val vm = open(Editor(), shown = earlier, healthOn = false)

        vm.onAction(SleepAction.OpenAddNap)
        runCurrent()

        val sheet = assertIs<SleepSheetUi.Nap>(vm.uiState.value.sheet)
        assertEquals(Instant.parse("2026-12-03T13:00:00Z"), sheet.initialStart)
        assertEquals(Instant.parse("2026-12-03T13:35:00Z"), sheet.initialEnd)
        assertEquals(false, sheet.healthOn)
    }

    @Test
    fun editingStartsFromTheNapsOwnWindowAndLeavesItOutOfItsOwnNeighbours() = runTest {
        val vm = open(Editor())

        vm.onAction(SleepAction.OpenEditNap(napB.key))
        runCurrent()

        val sheet = assertIs<SleepSheetUi.Nap>(vm.uiState.value.sheet)
        assertEquals(napB.key, sheet.editing)
        assertEquals(napB.start, sheet.initialStart)
        assertEquals(napB.end, sheet.initialEnd)
        assertEquals(listOf(DateInterval(napA.start, napA.end)), sheet.otherNaps, "the nap being edited is not its own neighbour")
    }

    @Test
    fun aSaveGoesToTheEditorAsAnAddOrAsAnEditOfTheOriginalAndThenTheSheetCloses() = runTest {
        val editor = Editor()
        val vm = open(editor)
        val start = Instant.parse("2026-12-06T14:00:00Z")
        val end = Instant.parse("2026-12-06T14:40:00Z")

        vm.onAction(SleepAction.OpenAddNap)
        runCurrent()
        vm.onAction(SleepAction.SaveNap(start, end))
        runCurrent()
        assertEquals(listOf(start to end), editor.added)
        assertNull(vm.uiState.value.sheet)

        vm.onAction(SleepAction.OpenEditNap(napB.key))
        runCurrent()
        vm.onAction(SleepAction.SaveNap(start, end))
        runCurrent()
        assertEquals(listOf(Triple(napB.key, start, end)), editor.edited, "an edit names the nap it replaces")
        assertNull(vm.uiState.value.sheet)
    }

    @Test
    fun aNapTheStoreRefusedOrFailedToSaveKeepsTheSheetOpenWithAWord() = runTest {
        val editor = Editor().apply { nap = NapSave.Refused }
        val vm = open(editor)
        vm.onAction(SleepAction.OpenAddNap)
        runCurrent()

        vm.onAction(SleepAction.SaveNap(Instant.parse("2026-12-06T14:00:00Z"), Instant.parse("2026-12-06T14:40:00Z")))
        runCurrent()
        val refused = assertIs<SleepSheetUi.Nap>(vm.uiState.value.sheet)
        assertEquals("This nap overlaps a night or another nap, so it was not saved.", refused.error)
        assertEquals(false, refused.saving)

        editor.nap = NapSave.Failed("SQLiteException")
        vm.onAction(SleepAction.SaveNap(Instant.parse("2026-12-06T14:00:00Z"), Instant.parse("2026-12-06T14:40:00Z")))
        runCurrent()
        assertEquals("The nap could not be saved. Nothing was changed.", assertIs<SleepSheetUi.Nap>(vm.uiState.value.sheet).error)
    }

    @Test
    fun everyNapRuleHasItsOwnSentence() {
        val all = listOf(
            NapEdit.Invalid.EndNotAfterStart, NapEdit.Invalid.TooShort(15), NapEdit.Invalid.TooLong(6), NapEdit.Invalid.NotDaytime,
            NapEdit.Invalid.InFuture, NapEdit.Invalid.OverlapsNight, NapEdit.Invalid.OverlapsNap,
        ).map(SleepEditWords::nap)
        assertEquals(all.size, all.toSet().size, "one sentence per rule: $all")
        assertEquals("A nap must be at least 15 minutes.", SleepEditWords.nap(NapEdit.Invalid.TooShort(15)))
        assertEquals("A nap can't be longer than 6 hours.", SleepEditWords.nap(NapEdit.Invalid.TooLong(6)))
    }

    // --- followed to Health Connect, through the real store ---

    private val zone = ZoneOffset.UTC
    private val bed = Instant.parse("2026-06-18T22:00:00Z")
    private val wake = Instant.parse("2026-06-19T06:00:00Z")
    private val napStart = Instant.parse("2026-06-19T13:00:00Z")
    private val napEnd = Instant.parse("2026-06-19T13:40:00Z")

    private class Switch(var on: Boolean)

    private class Rig(val world: HealthWorld, val editor: SleepEditor, val saves: MutableList<SaveEvent>, val switch: Switch)

    private suspend fun TestScope.rig(switchOn: Boolean): Rig {
        val switch = Switch(switchOn)
        val world = healthWorld(enabled = { switch.on })
        val hypnogram = listOf(
            SleepSegment(bed, wake, SleepStage.IN_BED),
            SleepSegment(bed.plusSeconds(1_800), wake.minusSeconds(900), SleepStage.ASLEEP_CORE),
        )
        SleepStore(world.db).saveSleepSummary(
            SleepStaging.summary(hypnogram), Instant.parse("2026-06-19T00:00:00Z"), bed, wake, bed.plusSeconds(1_800), wake.minusSeconds(900),
            SleepNightExtras(hypnogram = hypnogram), Instant.parse("2026-06-19T07:00:00Z"), zone,
        )
        val saves = mutableListOf<SaveEvent>()
        val editor = SleepEditor(
            database = { world.db }, ringIds = { emptyList() }, wallClock = { Instant.parse("2026-06-19T15:00:00Z") },
            requestHealthWrite = world.flush::request, healthOn = { switch.on }, record = { saves += it },
            io = StandardTestDispatcher(testScheduler),
        )
        return Rig(world, editor, saves, switch)
    }

    private fun naps(world: HealthWorld) = world.hc.records(RecordType.SLEEP_SESSION).map { it as SleepSession }.filter { it.meta.clientRecordId.startsWith("oc:nap:") }

    @Test
    fun anAddedNapArrivesAsOneSessionTitledNapAndAnEditReplacesItNeverAddsASecond() = runTest {
        val rig = rig(switchOn = true)

        assertEquals(NapSave.Saved(queuedForHealth = false), rig.editor.addNap(napStart, napEnd, zone))
        advanceUntilIdle()
        val added = naps(rig.world).single()
        assertEquals("oc:nap:${napStart.toEpochMilli()}", added.meta.clientRecordId)
        assertEquals("Nap", added.title)
        assertEquals(napEnd, added.end)

        val longer = napEnd.plusSeconds(1_200)
        assertEquals(NapSave.Saved(queuedForHealth = false), rig.editor.editNap(napStart, napStart, longer, zone))
        advanceUntilIdle()
        val edited = naps(rig.world).single()
        assertEquals(added.meta.clientRecordId, edited.meta.clientRecordId, "the same id, replaced")
        assertEquals(longer, edited.end)
        assertEquals(listOf(SaveKind.NAP_ADDED, SaveKind.NAP_EDITED), rig.saves.map { it.kind })
    }

    @Test
    fun withTheSwitchOffAnAddedNapWaitsAndNothingReachesHealthConnect() = runTest {
        val rig = rig(switchOn = false)

        assertEquals(NapSave.Saved(queuedForHealth = true), rig.editor.addNap(napStart, napEnd, zone))
        advanceUntilIdle()

        assertEquals(emptyList(), rig.world.port.calls, "no Health Connect call of any kind")
        assertEquals(listOf(SaveEvent(SaveKind.NAP_ADDED, Instant.parse("2026-06-19T15:00:00Z"), queuedForHealth = true)), rig.saves)
        assertEquals(1, SleepStore(rig.world.db).pendingNaps().size, "the nap is stored and waiting")

        rig.switch.on = true
        rig.world.flush.request()
        advanceUntilIdle()
        assertEquals(napEnd, naps(rig.world).single().end)
    }

    @Test
    fun aNapThatSharesTimeWithTheNightIsRefusedAndNothingIsRecorded() = runTest {
        val rig = rig(switchOn = true)

        assertEquals(NapSave.Refused, rig.editor.addNap(Instant.parse("2026-06-19T04:00:00Z"), Instant.parse("2026-06-19T04:45:00Z"), zone))
        advanceUntilIdle()

        assertEquals(emptyList(), rig.saves)
        assertEquals(emptyList(), rig.world.port.calls)
        assertTrue(SleepStore(rig.world.db).pendingNaps().isEmpty())
    }

    @Test
    fun editingANapThatIsNotStoredIsRefusedAndNothingIsRecorded() = runTest {
        val rig = rig(switchOn = true)

        assertEquals(NapSave.Refused, rig.editor.editNap(napStart, napStart, napEnd, zone))
        assertEquals(emptyList(), rig.saves)
    }
}
