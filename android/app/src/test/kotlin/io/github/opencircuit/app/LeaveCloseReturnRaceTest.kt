package io.github.opencircuit.app

import io.github.opencircuit.app.session.RingSessionController
import io.github.opencircuit.app.sync.SessionHistory
import io.github.opencircuit.ble.FakeRingLink
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ble.RingLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The leave-close guard runs off the main thread; the user's return runs on it. A close the guard
 * had already decided on must not land after the return has reconnected the ring (the ring would
 * be closed in front of the user, with a stale "reconnect on return" left behind).
 *
 * Deterministic, no stress loop: the guard's thread is held inside the link's disconnect (a latch),
 * i.e. after it decided to close, while the return runs on another real thread. With the lock the
 * return waits for the close and then reconnects; without it the return runs first, finds the link
 * up, reconnects nothing, and the close lands after it.
 */
class LeaveCloseReturnRaceTest {

    /** A link whose disconnect can be held on a latch, as the real one is slow to close; connect brings it up. */
    private class HeldLink(val fake: FakeRingLink) : RingLink by fake {
        @Volatile var hold: CountDownLatch? = null
        val closing = CountDownLatch(1)
        val heldCloseDone = CountDownLatch(1)

        override fun connect() {
            fake.connect()
            fake.setState(LinkState.Authenticated)
        }

        override fun disconnect() {
            val latch = hold
            if (latch != null) {
                closing.countDown()
                check(latch.await(10, TimeUnit.SECONDS)) { "the held close was never released" }
            }
            fake.disconnect()
            fake.setState(LinkState.Idle)
            if (latch != null) heldCloseDone.countDown()
        }
    }

    @Test
    fun aCloseTheGuardHadDecidedOnNeverLandsAfterTheUsersReturn() {
        val executor = Executors.newFixedThreadPool(2)
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        try {
            val link = HeldLink(FakeRingLink(testRing))
            link.fake.setState(LinkState.Authenticated)
            val session = RingSessionController(
                link,
                scope,
                monotonicMillis = { System.nanoTime() / 1_000_000 },
                log = {},
                history = SessionHistory(SessionHistory.NONE.store, wallClock = SessionHistory.NONE.wallClock, disconnectAfterSync = { true }),
            )

            // The user leaves: the link is closed now, and the guard starts on its own thread.
            session.onAppLeft(switchOn = true, changingConfigurations = false)
            assertEquals(LinkState.Idle, session.state.value, "the switch closed the link on leaving")

            // The link comes up again by itself while away; the guard decides to close and is held inside the close.
            link.hold = CountDownLatch(1)
            // A different state from the one the leave closed, so it cannot be mistaken for the queued close's stale reading.
            link.fake.setState(LinkState.Connecting)
            assertTrue(link.closing.await(10, TimeUnit.SECONDS), "the guard decided to close")

            // The user comes back, on another thread, while the close is in flight.
            val returning = Thread { session.onAppReturned() }
            returning.start()
            // Without the lock the return finishes now; with it, it waits for the guard's close.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (returning.state != Thread.State.BLOCKED && returning.state != Thread.State.TERMINATED) {
                check(System.nanoTime() < deadline) { "the return neither finished nor waited" }
                Thread.sleep(1)
            }
            link.hold!!.countDown()
            returning.join(10_000)
            assertEquals(Thread.State.TERMINATED, returning.state, "the return finished")

            // The guard's close (the second: the first was the leave's own) has finished too, whichever came first.
            assertTrue(link.heldCloseDone.await(10, TimeUnit.SECONDS), "the guard's close finished")

            assertNotEquals(LinkState.Idle, session.state.value, "the ring is up after the return: no close landed after it")
            assertEquals(1, link.fake.connectCalls, "the return reconnected the ring")
        } finally {
            scope.cancel()
            executor.shutdownNow()
        }
    }
}
