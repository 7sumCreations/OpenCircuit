package io.github.opencircuit.app

import io.github.opencircuit.app.details.LiveEventKind
import io.github.opencircuit.app.live.LiveMode
import io.github.opencircuit.app.live.MeasureEnd
import io.github.opencircuit.app.live.MeasureEndReason
import io.github.opencircuit.app.ring.RingAction
import io.github.opencircuit.app.session.RingSessionController
import io.github.opencircuit.app.session.SessionHost
import io.github.opencircuit.app.today.TodayCommands
import io.github.opencircuit.app.today.todayCommands
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ringkit.Command
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Today's Measure heart rate, end to end on virtual time: the real session (the real drain over the
 * real store, the real live measure, the real automatic live heart rate) on a fake ring that answers
 * the live entry and the polls as the real one does, driven through Today's own commands.
 *
 * A tap while the automatic heart rate runs takes it over (a fresh measure the wearer owns, with no
 * moment free for a sync); a tap with nothing measuring starts the wearer's own; a tap during a sync
 * or with the ring not connected is refused, writes nothing to the ring and leaves one line for
 * Connection details. Each case checks what was written to the ring, not only the end state.
 */
class MeasureHeartRateTest {

    private val heartRateMode = "060100"
    private val spo2Mode = "060200"

    private suspend fun TestScope.build(visible: MutableStateFlow<Boolean> = MutableStateFlow(true)): SyncWorld = syncWorld(
        todayVisible = visible,
        appInForeground = MutableStateFlow(true),
    ) { scope, now ->
        RingFake(
            scope,
            now,
            mapOf(Command.SYNC_CHANNEL_SLEEP to HistoryTestPages.backlog(3)),
            postAuthReply = TestFrames.wornDescriptor,
            statusReply = TestFrames.wornDescriptor,
        )
    }

    private class Host(session: RingSessionController) : SessionHost {
        override val current: StateFlow<RingSessionController?> = MutableStateFlow(session)
        override fun reconnectRemembered() = Unit
        override fun stopReconnecting() = Unit
    }

    private fun commands(w: SyncWorld, refused: MutableList<LiveEventKind>): TodayCommands = todayCommands(Host(w.session)) { refused += it }

    private fun TestScope.untilSyncEnds(w: SyncWorld, before: Any? = w.session.sync.state.value.last): Long {
        val until = testScheduler.currentTime + 300_000
        while (w.session.sync.state.value.last === before) {
            check(testScheduler.currentTime < until) { "the sync did not end" }
            advanceTimeBy(50)
            runCurrent()
        }
        return testScheduler.currentTime
    }

    private fun SyncWorld.timesOf(hex: String, from: Long) = ring.writes.filter { it.hex == hex && it.atMillis >= from }.map { it.atMillis }

    @Test
    fun aTapWhileTheAutomaticHeartRateRunsTakesItOverWithAFreshWarmUpAndNoMomentForASync() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            w.viewModel.onAction(RingAction.SyncNow)
            runCurrent()
            val end = untilSyncEnds(w)
            advanceTo(end + 30_000)
            val auto = w.session.liveMeasure.state.value
            assertEquals(LiveMode.HEART_RATE, auto.mode)
            assertTrue(auto.auto, "the automatic heart rate runs")

            commands(w, refused).measureHeartRate()
            runCurrent()
            val tapped = testScheduler.currentTime

            val taken = w.session.liveMeasure.state.value
            assertEquals(LiveMode.HEART_RATE, taken.mode)
            assertFalse(taken.auto, "the wearer owns the measure now")
            assertNull(taken.newest, "a fresh warm-up: no reading carried over from the automatic measure")
            assertNull(taken.settledHeartRate)
            val autoEnd: MeasureEnd = w.session.liveMeasure.lastEnd.value!!
            assertEquals(Triple(LiveMode.HEART_RATE, true, MeasureEndReason.YIELDED), Triple(autoEnd.mode, autoEnd.auto, autoEnd.reason), "the automatic measure stood down for the wearer's")
            assertFalse(w.session.sync.syncNow(), "the link passed from one measure to the other with no moment a sync could take it")
            advanceTo(tapped + 1_000)
            assertTrue(w.timesOf(heartRateMode, tapped).isNotEmpty(), "the heart-rate entry was written again for the wearer's measure")
            assertEquals(emptyList(), refused)
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aTapWithNothingMeasuringStartsTheWearersOwnMeasure() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            assertEquals(LinkState.Authenticated, w.session.state.value)
            assertNull(w.session.liveMeasure.state.value.mode, "no sync yet, so no automatic heart rate")

            commands(w, refused).measureHeartRate()
            runCurrent()
            val tapped = testScheduler.currentTime
            advanceTo(tapped + 1_000)

            val state = w.session.liveMeasure.state.value
            assertEquals(LiveMode.HEART_RATE, state.mode)
            assertFalse(state.auto)
            assertTrue(w.timesOf(heartRateMode, tapped).isNotEmpty())
            assertEquals(emptyList(), refused)
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aTapDuringASyncIsRefusedWritesNothingAndLeavesOneLine() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            w.viewModel.onAction(RingAction.SyncNow)
            runCurrent()
            advanceTo(testScheduler.currentTime + 200)
            assertTrue(w.session.sync.state.value.syncing, "the drain runs")
            val before = w.session.sync.state.value.last

            commands(w, refused).measureHeartRate()
            runCurrent()
            val tapped = testScheduler.currentTime

            assertFalse(w.session.liveMeasure.isMeasuring.value, "no measure began")
            assertEquals(listOf(LiveEventKind.HEART_RATE_REFUSED_SYNCING), refused)
            val end = untilSyncEnds(w, before)
            assertEquals(emptyList(), w.timesOf(heartRateMode, tapped).filter { it < end }, "no live command written during the drain")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun anSpO2TapDuringASyncIsRefusedTooAndLeavesItsOwnLine() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            w.viewModel.onAction(RingAction.SyncNow)
            runCurrent()
            advanceTo(testScheduler.currentTime + 200)
            assertTrue(w.session.sync.state.value.syncing)
            val before = w.session.sync.state.value.last

            commands(w, refused).measureSpO2()
            runCurrent()
            val tapped = testScheduler.currentTime

            assertEquals(listOf(LiveEventKind.SPO2_REFUSED_SYNCING), refused)
            val end = untilSyncEnds(w, before)
            assertEquals(emptyList(), w.timesOf(spo2Mode, tapped).filter { it < end })
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aTapWithTheLinkDownIsRefusedWritesNothingAndLeavesOneLine() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            w.ring.dropLink()
            runCurrent()
            assertTrue(w.session.state.value != LinkState.Authenticated, "the link is down")
            val tapped = testScheduler.currentTime

            commands(w, refused).measureHeartRate()
            commands(w, refused).measureSpO2()
            runCurrent()

            assertFalse(w.session.liveMeasure.isMeasuring.value)
            assertNull(w.session.liveMeasure.lastEnd.value, "no measure was even begun (none ended)")
            assertEquals(listOf(LiveEventKind.HEART_RATE_REFUSED_NOT_CONNECTED, LiveEventKind.SPO2_REFUSED_NOT_CONNECTED), refused)
            assertEquals(emptyList(), w.ring.writes.filter { it.atMillis >= tapped }.map { it.hex }.filter { it == heartRateMode || it == spo2Mode })
        } finally {
            w.db.close()
        }
    }

    @Test
    fun stopEndsTheWearersHeartRateMeasureAsAStop() = runTest {
        val w = build()
        try {
            val refused = mutableListOf<LiveEventKind>()
            advanceTo(1_000)
            val today = commands(w, refused)
            today.measureHeartRate()
            runCurrent()
            advanceTo(testScheduler.currentTime + 5_000)
            assertFalse(w.session.liveMeasure.state.value.auto)

            today.stopMeasure()
            runCurrent()

            val end = w.session.liveMeasure.lastEnd.value!!
            assertEquals(LiveMode.HEART_RATE, end.mode)
            assertFalse(end.auto)
            assertEquals(MeasureEndReason.STOPPED, end.reason)
            assertNull(w.session.liveMeasure.state.value.mode)
        } finally {
            w.db.close()
        }
    }
}
