package io.github.opencircuit.app

import io.github.opencircuit.app.live.LiveMode
import io.github.opencircuit.app.sync.SyncOutcome
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ringkit.Command
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * "Disconnect after syncing" ON: once the user leaves the app, the link is closed and stays closed
 * until they come back — whatever state the link was in when they left, and whatever brings it up
 * while they are away (the link's own retry after a drop, a slow ring finishing its auth), except a
 * sync, whose own end closes it. Each close leaves a line in Connection details, so the owner can
 * read afterwards that it happened, even though their return reconnects the ring at once.
 *
 * The real session (real drain, real store, real live measure, the automatic syncs) on a fake ring,
 * daytime, the app in front and Today on screen until the user leaves. The leave and the return
 * are made as the activity's stop and start make them.
 */
class LeaveCloseGuardTest {

    private val afternoon = Instant.parse("2026-10-08T14:00:00Z")
    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC)

    private class Screen(val visible: MutableStateFlow<Boolean>, val foreground: MutableStateFlow<Boolean>)

    private suspend fun TestScope.world(screen: Screen, notStreamingAfterMillis: Long? = null): SyncWorld = syncWorld(
        triggers = true,
        wallStart = afternoon,
        todayVisible = screen.visible,
        appInForeground = screen.foreground,
    ) { scope, now ->
        RingFake(
            scope,
            now,
            mapOf(Command.SYNC_CHANNEL_SLEEP to HistoryTestPages.backlog(3)),
            notStreamingAfterMillis = notStreamingAfterMillis,
        )
    }

    private fun front() = Screen(MutableStateFlow(true), MutableStateFlow(true))

    /** As the activity's stop: Today pauses, the app leaves the front, the sync and the session are told. */
    private fun TestScope.leave(w: SyncWorld, screen: Screen, changingConfigurations: Boolean = false) {
        if (!changingConfigurations) {
            screen.visible.value = false
            screen.foreground.value = false
        }
        w.session.sync.onAppStopped(changingConfigurations)
        w.session.onAppLeft(w.prefs.disconnectAfterSync, changingConfigurations)
        runCurrent()
    }

    /** As the activity's start: the app is in front, a paused sync resumes, the session is told; Today shows. */
    private fun TestScope.comeBack(w: SyncWorld, screen: Screen) {
        screen.foreground.value = true
        w.session.sync.onAppStarted()
        w.session.onAppReturned()
        screen.visible.value = true
        runCurrent()
    }

    /** The launch's link-up sync ran to COMPLETE with the app in front; live heart rate runs on the held link. */
    private fun TestScope.syncedAndLive(w: SyncWorld) {
        val end = untilSyncEnds(w, before = null)
        assertEquals(SyncOutcome.COMPLETE, w.session.sync.state.value.last?.outcome)
        advanceTo(end + 10_000)
        assertEquals(LinkState.Authenticated, w.session.state.value, "in front: the link is held")
        assertEquals(LiveMode.HEART_RATE, w.session.liveMeasure.state.value.mode, "live heart rate runs on Today")
    }

    private fun TestScope.untilSyncEnds(w: SyncWorld, before: Any? = w.session.sync.state.value.last): Long {
        val until = testScheduler.currentTime + 300_000
        while (w.session.sync.state.value.last === before) {
            check(testScheduler.currentTime < until) { "the sync did not end" }
            advanceTimeBy(50)
            runCurrent()
        }
        return testScheduler.currentTime
    }

    private fun TestScope.untilAuthenticated(w: SyncWorld) {
        val until = testScheduler.currentTime + 120_000
        while (w.session.state.value != LinkState.Authenticated) {
            check(testScheduler.currentTime < until) { "the link did not come back" }
            advanceTimeBy(100)
            runCurrent()
        }
    }

    /**
     * The real link drops: it shows `Reconnecting` and retries by itself after its delay. The fake
     * goes idle on a drop, so the state is set as the real link sets it.
     */
    private fun TestScope.dropAndRetrying(w: SyncWorld) {
        w.ring.dropLink()
        w.ring.fake.setState(LinkState.Reconnecting(1, Duration.ofSeconds(2)))
        runCurrent()
    }

    /** The real link's retry comes due: only a link still wanting the ring (still `Reconnecting`) connects again. */
    private fun TestScope.retryComesDue(w: SyncWorld) {
        if (w.session.state.value !is LinkState.Reconnecting) return
        w.ring.fake.setState(LinkState.Idle)
        w.ring.reconnectOnItsOwn()
        runCurrent()
    }

    private fun SyncWorld.eventsFrom(atMillis: Long, what: String) = ring.events.filter { it.atMillis >= atMillis && it.what == what }

    private fun SyncWorld.leaveRow(): String? = viewModel.uiState.value.details.rows.firstOrNull { it.label == LEAVE_ROW }?.value

    private fun wallAt(millis: Long): String = clock.format(afternoon.plusMillis(millis))

    @Test
    fun aLinkThatWasRetryingWhenTheUserLeftIsClosedAndNeverComesUpWhileAway() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            dropAndRetrying(w)
            val left = testScheduler.currentTime
            leave(w, screen)
            assertEquals(LinkState.Idle, w.session.state.value, "the switch closes a link that was retrying when the user left")
            advanceTo(left + 2_000)
            retryComesDue(w)
            advanceTo(left + 60_000)
            assertEquals(LinkState.Idle, w.session.state.value, "still closed a minute later")
            assertEquals(emptyList(), w.eventsFrom(left, "authenticated"), "nothing brought the link up while the user was away")
            assertEquals(1, w.ring.events.count { it.what == "commit returned" }, "no sync ran while away")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aLinkThatWasRetryingWhenTheUserLeftComesBackWithThemAndLiveHeartRateStartsAgain() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            dropAndRetrying(w)
            leave(w, screen)
            advanceTo(testScheduler.currentTime + 30_000)
            comeBack(w, screen)
            untilAuthenticated(w)
            val up = testScheduler.currentTime
            advanceTo(up + 15_000)
            assertEquals(LiveMode.HEART_RATE, w.session.liveMeasure.state.value.mode, "back inside the throttle: live heart rate again")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aLinkStillComingUpWhenTheUserLeftIsClosedBeforeItAuthenticates() = runTest {
        val screen = front()
        val w = world(screen, notStreamingAfterMillis = 10_000)
        try {
            syncedAndLive(w)
            // The user's own Disconnect, then a reconnect on a slow ring (it authenticates only on its own first frame).
            w.session.link.disconnect()
            runCurrent()
            w.ring.connectMillis = 40_000
            w.session.reconnect()
            advanceTo(testScheduler.currentTime + 12_000)
            assertEquals(LinkState.NotStreaming, w.session.state.value)
            val left = testScheduler.currentTime
            leave(w, screen)
            assertEquals(LinkState.Idle, w.session.state.value, "a link still coming up is closed when the user leaves")
            advanceTo(left + 60_000)
            assertEquals(emptyList(), w.eventsFrom(left, "authenticated"), "it never authenticated while the user was away")
            assertEquals(LinkState.Idle, w.session.state.value)
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aSyncRunningAtHomeThatEndsWithTheLinkDownLeavesNoLinkAndNoSyncWhileAway() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            // Home pressed while the sync writes its log: its commit returned while the app was in front,
            // so it kept the link; it is still running when the user leaves, and the link drops before it ends.
            var left = -1L
            w.store.duringLogAppend = {
                if (screen.foreground.value) {
                    left = testScheduler.currentTime
                    screen.visible.value = false
                    screen.foreground.value = false
                    w.session.sync.onAppStopped(changingConfigurations = false)
                    w.session.onAppLeft(w.prefs.disconnectAfterSync, changingConfigurations = false)
                    w.ring.dropLink()
                    w.ring.fake.setState(LinkState.Reconnecting(1, Duration.ofSeconds(2)))
                }
            }
            untilSyncEnds(w, before = null)
            assertTrue(left >= 0, "the user left during the sync")
            val ended = testScheduler.currentTime
            advanceTo(ended + 2_000)
            retryComesDue(w)
            advanceTo(ended + 60_000)
            assertEquals(LinkState.Idle, w.session.state.value, "closed after the sync's end, though the link was down at that instant")
            assertEquals(emptyList(), w.eventsFrom(left, "authenticated"), "the link's retry never brought it up while away")
            assertEquals(1, w.ring.events.count { it.what == "commit returned" }, "no second sync ran while away")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun liveHeartRatesNextBudgetNeverReopensTheLinkWhileAway() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            val left = testScheduler.currentTime
            leave(w, screen)
            assertEquals(LinkState.Idle, w.session.state.value)
            advanceTo(left + 200_000) // past two 90 s heart-rate budgets
            assertEquals(LinkState.Idle, w.session.state.value, "stays closed")
            assertEquals(emptyList(), w.eventsFrom(left, "connect"), "nothing connected while away")
            assertFalse(w.ring.writes.any { it.atMillis > left && it.hex == HR_MODE }, "live heart rate did not start again while away")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun withTheSwitchOffLeavingKeepsTheLink() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            w.prefs.setDisconnectAfterSync(false)
            syncedAndLive(w)
            val left = testScheduler.currentTime
            leave(w, screen)
            advanceTo(left + 60_000)
            assertEquals(LinkState.Authenticated, w.session.state.value, "the switch is off: the link is kept")
            assertEquals(emptyList(), w.eventsFrom(left, "disconnect"))
            assertEquals(null, w.leaveRow()?.takeIf { "closed" in it }, "nothing was closed, so nothing says so")
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aConfigurationChangeClosesNothing() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            dropAndRetrying(w)
            val left = testScheduler.currentTime
            leave(w, screen, changingConfigurations = true)
            assertTrue(w.session.state.value is LinkState.Reconnecting, "a rotation is not the user leaving")
            advanceTo(left + 2_000)
            retryComesDue(w)
            advanceTo(left + 60_000)
            assertEquals(LinkState.Authenticated, w.session.state.value, "the link came back and is held")
            assertEquals(emptyList(), w.eventsFrom(left, "disconnect"))
        } finally {
            w.db.close()
        }
    }

    @Test
    fun closingWhenTheUserLeftLeavesALineInConnectionDetailsAndItsCopyText() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            val left = testScheduler.currentTime
            leave(w, screen)
            advanceTo(left + 30_000)
            val back = testScheduler.currentTime
            comeBack(w, screen)
            untilAuthenticated(w)
            runCurrent()
            val row = assertNotNull(w.leaveRow(), "Connection details has the row")
            val closed = "${wallAt(left)} closed the link when you left the app"
            assertTrue(closed in row, row)
            assertTrue("${wallAt(back)} you came back: reconnecting" in row, row)
            val copy = w.viewModel.uiState.value.details.copyText
            assertTrue("$LEAVE_ROW: " in copy && closed in copy, copy)
        } finally {
            w.db.close()
        }
    }

    @Test
    fun aLinkFoundUpWhileAwayIsClosedAndSaysSo() = runTest {
        val screen = front()
        val w = world(screen)
        try {
            syncedAndLive(w)
            val left = testScheduler.currentTime
            leave(w, screen)
            assertEquals(LinkState.Idle, w.session.state.value)
            // Anything that brings the link up while the user is away (here the link's own reconnect).
            advanceTo(left + 5_000)
            val found = testScheduler.currentTime
            w.ring.reconnectOnItsOwn()
            runCurrent()
            assertEquals(LinkState.Idle, w.session.state.value, "closed again at once")
            advanceTo(left + 60_000)
            assertEquals(emptyList(), w.eventsFrom(left, "authenticated"))
            val row = assertNotNull(w.leaveRow())
            assertTrue("${wallAt(found)} the link came up while you were away: closed it" in row, row)
        } finally {
            w.db.close()
        }
    }

    private companion object {
        const val LEAVE_ROW = "Closed on leaving"
        const val HR_MODE = "060100"
    }
}
