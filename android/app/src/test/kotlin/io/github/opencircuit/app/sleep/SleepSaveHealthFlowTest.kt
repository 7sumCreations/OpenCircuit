package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.healthWorld
import io.github.opencircuit.health.RecordType
import io.github.opencircuit.health.SleepSession
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A night edit saved on the Sleep tab, followed all the way: the sheet, the editor, the real store,
 * the post-save Health write and a Health Connect that enforces the platform's rules. An edited
 * night reaches it as ONE session (a second edit replaces it, never adds one); with the Send to
 * Health Connect switch off no call of any kind reaches it and the edit waits, queued, until the
 * switch is turned on. An unchanged save stores nothing, writes nothing and says nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SleepSaveHealthFlowTest {

    private val zone = ZoneOffset.UTC
    private val bed = Instant.parse("2026-06-18T22:00:00Z")
    private val wake = Instant.parse("2026-06-19T06:00:00Z")
    private val key = Instant.parse("2026-06-19T00:00:00Z")
    private val hypnogram = listOf(
        SleepSegment(bed, wake, SleepStage.IN_BED),
        SleepSegment(bed.plusSeconds(1_800), bed.plusSeconds(10_800), SleepStage.ASLEEP_CORE),
        SleepSegment(bed.plusSeconds(10_800), bed.plusSeconds(14_400), SleepStage.ASLEEP_DEEP),
        SleepSegment(bed.plusSeconds(14_400), wake.minusSeconds(900), SleepStage.ASLEEP_REM),
    )

    private class Rig(val world: io.github.opencircuit.app.HealthWorld, val editor: SleepEditor, val saves: MutableList<SaveEvent>, val switch: Switch)

    private class Switch(var on: Boolean)

    private suspend fun TestScope.rig(switchOn: Boolean): Rig {
        val switch = Switch(switchOn)
        val world = healthWorld(enabled = { switch.on })
        SleepStore(world.db).saveSleepSummary(
            SleepStaging.summary(hypnogram), key, bed, wake, bed.plusSeconds(1_800), wake.minusSeconds(900),
            SleepNightExtras(hypnogram = hypnogram), Instant.parse("2026-06-19T07:00:00Z"), zone,
        )
        val saves = mutableListOf<SaveEvent>()
        val editor = SleepEditor(
            database = { world.db },
            ringIds = { emptyList() },
            wallClock = { Instant.parse("2026-06-19T08:00:00Z") },
            requestHealthWrite = world.flush::request,
            healthOn = { switch.on },
            record = { saves += it },
            io = StandardTestDispatcher(testScheduler),
        )
        return Rig(world, editor, saves, switch)
    }

    private fun sessions(world: io.github.opencircuit.app.HealthWorld) = world.hc.records(RecordType.SLEEP_SESSION).map { it as SleepSession }

    private suspend fun edit(rig: Rig, wakeAt: Instant): NightSave {
        val sheet = assertNotNull(rig.editor.openNight(key, zone))
        return rig.editor.saveNight(key, SleepEdit.Times(bed, bed.plusSeconds(1_800), wakeAt), sheet, zone)
    }

    @Test
    fun anEditedNightReachesHealthConnectAsOneSessionAndASecondEditReplacesIt() = runTest {
        val rig = rig(switchOn = true)

        val first = assertIs<NightSave.Saved>(edit(rig, wake.plusSeconds(1_800)))
        advanceUntilIdle()
        assertEquals(false, first.queuedForHealth)
        val afterFirst = sessions(rig.world).single()
        assertEquals(wake.plusSeconds(1_800), afterFirst.end, "the edited wake")
        assertEquals(bed, afterFirst.start)

        edit(rig, wake.plusSeconds(3_600))
        advanceUntilIdle()
        val afterSecond = sessions(rig.world).single()
        assertEquals(afterFirst.meta.clientRecordId, afterSecond.meta.clientRecordId, "the same record, replaced")
        assertEquals(wake.plusSeconds(3_600), afterSecond.end)
        assertEquals(listOf(SaveKind.NIGHT_EDITED, SaveKind.NIGHT_EDITED), rig.saves.map { it.kind })
        assertTrue(rig.saves.none { it.queuedForHealth })
    }

    @Test
    fun withTheSwitchOffNothingReachesHealthConnectAndTheEditWaitsQueuedUntilItIsTurnedOn() = runTest {
        val rig = rig(switchOn = false)

        val saved = assertIs<NightSave.Saved>(edit(rig, wake.plusSeconds(1_800)))
        advanceUntilIdle()

        assertEquals(true, saved.queuedForHealth)
        assertEquals(emptyList(), rig.world.port.calls, "no Health Connect call of any kind while the switch is off")
        assertEquals(emptyList(), rig.world.hc.records(RecordType.SLEEP_SESSION))
        assertEquals(1, SleepStore(rig.world.db).pendingSleepReconciles().size, "the edit is queued")
        assertEquals(listOf(SaveEvent(SaveKind.NIGHT_EDITED, Instant.parse("2026-06-19T08:00:00Z"), queuedForHealth = true)), rig.saves)

        rig.switch.on = true
        rig.world.flush.request()
        advanceUntilIdle()

        val session = sessions(rig.world).single()
        assertEquals(wake.plusSeconds(1_800), session.end, "turning the switch on writes the waiting edit, once")
    }

    @Test
    fun anUnchangedSaveStoresNothingWritesNothingAndSaysNothing() = runTest {
        val rig = rig(switchOn = true)

        // Seconds apart from the stored minutes: the same picker minutes.
        val sheet = assertNotNull(rig.editor.openNight(key, zone))
        val same = SleepEdit.Times(bed, bed.plusSeconds(1_800), wake.minusSeconds(900))
        assertEquals(NightSave.Unchanged, rig.editor.saveNight(key, same, sheet, zone))
        advanceUntilIdle()

        assertEquals(emptyList(), rig.saves)
        assertEquals(emptyList(), rig.world.port.calls)
        assertEquals(emptyList(), SleepStore(rig.world.db).pendingSleepReconciles())
    }

    @Test
    fun aSaveTheRulesRefuseStoresNothingAndSaysNothing() = runTest {
        val rig = rig(switchOn = true)
        val sheet = assertNotNull(rig.editor.openNight(key, zone))

        val out = rig.editor.saveNight(key, SleepEdit.Times(bed, bed.plusSeconds(1_800), sheet.bounds.latest.plusSeconds(3_600)), sheet, zone)

        assertEquals(NightSave.Rejected(SleepEdit.Invalid.EndAfterLatest), out)
        assertEquals(emptyList(), rig.saves)
        assertEquals(emptyList(), SleepStore(rig.world.db).pendingSleepReconciles())
    }

    @Test
    fun aNightThatIsNoLongerStoredHasNoSheetAndNoSave() = runTest {
        val rig = rig(switchOn = true)
        val gone = Instant.parse("2026-05-01T00:00:00Z")
        assertEquals(null, rig.editor.openNight(gone, zone))
    }
}
