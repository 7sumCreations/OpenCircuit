package io.github.opencircuit.app

import io.github.opencircuit.app.session.LeaveEvent
import io.github.opencircuit.app.session.RingSessionController
import io.github.opencircuit.app.sync.SessionHistory
import io.github.opencircuit.ble.FakeRingLink
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ble.RingLink
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The real link's disconnect only queues the close: the state stays up for a moment after
 * `disconnect()` returns and settles to Idle later. These tests keep that gap open ([AsyncLink]
 * settles only when told) to pin what the leave-close and the user's return do inside it.
 */
class LeaveCloseAsyncCloseTest {

    private class AsyncLink(val fake: FakeRingLink) : RingLink by fake {
        var connects = 0
        var disconnects = 0

        override fun connect() {
            connects++
            fake.connect()
        }

        override fun disconnect() {
            disconnects++
        }

        /** The queued close is processed. */
        fun settle() = fake.setState(LinkState.Idle)
    }

    private fun TestScope.session(link: AsyncLink) = RingSessionController(
        link,
        backgroundScope,
        monotonicMillis = { testScheduler.currentTime },
        log = {},
        history = SessionHistory(SessionHistory.NONE.store, wallClock = SessionHistory.NONE.wallClock, disconnectAfterSync = { true }),
    )

    private fun up() = AsyncLink(FakeRingLink(testRing)).also { it.fake.setState(LinkState.Authenticated) }

    @Test
    fun aReturnBeforeTheQueuedCloseSettlesStillReconnects() = runTest {
        val link = up()
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        assertEquals(LinkState.Authenticated, session.state.value, "the close is queued, not yet processed")

        session.onAppReturned()
        link.settle()
        runCurrent()

        assertEquals(1, link.connects, "the return asked for the connection that the leave had closed")
    }

    @Test
    fun aSecondLeaveWithoutAReturnKeepsTheReconnectOnReturn() = runTest {
        val link = up()
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        link.settle()
        runCurrent()

        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        session.onAppReturned()
        runCurrent()

        assertEquals(1, link.connects, "the first leave's close is still owed a reconnect")
    }

    @Test
    fun aLinkTheUserClosedThemselvesStaysClosedOnReturn() = runTest {
        val link = AsyncLink(FakeRingLink(testRing))
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        session.onAppReturned()
        runCurrent()

        assertEquals(0, link.connects)
        assertEquals(0, link.disconnects)
    }

    @Test
    fun oneLeaveClosesTheLinkOnce() = runTest {
        val link = up()
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        link.settle()
        runCurrent()

        assertEquals(1, link.disconnects, "the guard's first look at the not-yet-settled link is not a second close")
    }

    @Test
    fun aRetryCounterThatMovesBeforeTheQueuedCloseSettlesIsNotASecondClose() = runTest {
        val link = AsyncLink(FakeRingLink(testRing))
        link.fake.setState(LinkState.Reconnecting(1, Duration.ofSeconds(2)))
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()

        link.fake.setState(LinkState.Reconnecting(2, Duration.ofSeconds(2)))
        runCurrent()

        assertEquals(1, link.disconnects, "the same kind of state, one attempt later, is still the one the close found")
        assertEquals(1, session.leaveEvents.value.size, "and is no new event in Connection details")
    }

    @Test
    fun aDifferentKindOfStateBeforeTheQueuedCloseSettlesIsALinkUpAndIsClosedAgain() = runTest {
        val link = up()
        val session = session(link)
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        assertEquals(1, link.disconnects)

        // Something brought the link up again (a different kind from the one the leave's close found).
        link.fake.setState(LinkState.Connecting)
        runCurrent()

        assertEquals(2, link.disconnects, "a link coming up while away is closed again")
        assertEquals(
            listOf(LeaveEvent.Kind.CLOSED_ON_LEAVING, LeaveEvent.Kind.FOUND_UP_WHILE_AWAY),
            session.leaveEvents.value.map { it.kind },
        )
    }

    @Test
    fun aReturnDuringASyncStillSettlesTheQueuedCloseSoALaterReturnDoesNotReconnectAnUpLink() = runTest {
        var switchOn = true
        val link = up()
        val session = RingSessionController(
            link,
            backgroundScope,
            monotonicMillis = { testScheduler.currentTime },
            log = {},
            history = SessionHistory(SessionHistory.NONE.store, wallClock = SessionHistory.NONE.wallClock, disconnectAfterSync = { switchOn }),
        )
        // Leave: the close is queued and the link still reads up.
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        // A sync starts on that still-up link, and the user comes back while it runs: the return has nothing to connect.
        assertTrue(session.syncNow(), "the sync started")
        runCurrent()
        assertTrue(session.sync.isSyncing.value, "the sync is running")
        session.onAppReturned()
        runCurrent()
        assertEquals(0, link.connects, "the sync is the connection; the return connects nothing")

        // Leave again while the sync still runs (a debt of a reconnect), then the switch goes off and the sync ends with the link up.
        session.onAppLeft(switchOn = true, changingConfigurations = false)
        runCurrent()
        switchOn = false
        var guard = 0
        while (session.sync.isSyncing.value) {
            check(++guard < 2_000) { "the sync did not end" }
            testScheduler.advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(LinkState.Authenticated, session.state.value, "the link was not closed (no close of ours is queued)")

        session.onAppReturned()
        runCurrent()
        assertEquals(0, link.connects, "no close of ours is pending, so a link that is up is left alone")
    }
}
