package io.github.opencircuit.app.session

import io.github.opencircuit.app.live.AutoLive
import io.github.opencircuit.app.live.LiveMeasureController
import io.github.opencircuit.app.live.LiveReadings
import io.github.opencircuit.app.ring.DeviceStatusModel
import io.github.opencircuit.app.sync.HistoryDrainController
import io.github.opencircuit.app.sync.HistoryPages
import io.github.opencircuit.app.sync.SessionHistory
import io.github.opencircuit.app.sync.SyncLifecycle
import io.github.opencircuit.app.sync.SyncRecords
import io.github.opencircuit.app.sync.SyncTriggers
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ble.LinkTeardown
import io.github.opencircuit.ble.RefusalReason
import io.github.opencircuit.ble.RingLink
import io.github.opencircuit.ble.SendResult
import io.github.opencircuit.ringkit.Command
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One thing "Disconnect after syncing" did because the user left the app, kept for Connection
 * details: the owner's return reconnects the ring at once, so without this nothing shows that the
 * link was ever closed. A time and a kind only; never a reading.
 */
data class LeaveEvent(val at: Instant, val kind: Kind) {
    enum class Kind {
        /** The user left; the link (up, coming up, or retrying) was closed then. */
        CLOSED_ON_LEAVING,

        /** The sync running when the user left ended with the link still open; it was closed then. */
        CLOSED_AFTER_SYNC,

        /** Something brought the link up while the user was away; it was closed again. */
        FOUND_UP_WHILE_AWAY,

        /** The user came back to a link the switch had closed: it reconnects. */
        RECONNECTED_ON_RETURN,
    }
}

/** The link's torn-down connections as the app saw them. */
data class SessionTeardowns(
    /** How many connections were torn down since the app started collecting. */
    val count: Int = 0,
    /** The most recent one, or null if none yet. */
    val last: LinkTeardown? = null,
    /** Frames the link dropped at those teardowns, in all. */
    val undeliveredFrames: Int = 0,
)

/**
 * The app's session with one ring: the ONLY collector of the link's [RingLink.frames] and
 * [RingLink.teardowns]. Each flow takes one collector at a time (a second collection while one
 * runs fails), and this controller holds one collection of each for the whole session and never
 * starts another, so every feature reaches frames through [dispatcher] (registering a handler for
 * its opcode), never through the flow. Because nothing restarts a collection that ended, the
 * dispatcher contains a handler's exception instead of letting it end the collection.
 *
 * Routes: `0x10` / `0x87` descriptors → [deviceStatus] and [liveReadings]; `0x15` live samples and `0x86` mode
 * answers → [liveMeasure]; `0x11` heartbeats (the link already answered them) and `0x81` status
 * replies (the link answers the `81 00` challenge itself; what reaches the app is the ring's
 * `81 01 …` answer to the auth reply) are ignored; everything else is counted by the dispatcher.
 * A torn-down connection, or the link leaving [LinkState.Authenticated], stops a running live
 * measure. While the link is authenticated and idle, [keepalive] writes the status
 * query on its cadence and asks for a fresh status after each measure. Every collection runs in
 * [scope], which outlives any one screen.
 */
class RingSessionController(
    /** The link to the ring. */
    val link: RingLink,
    private val scope: CoroutineScope,
    /** Monotonic milliseconds (never jumps with the wall clock); virtual time in tests. */
    monotonicMillis: () -> Long,
    private val log: (String) -> Unit,
    /** Where the ring's history is kept; without one every page is refused and stays on the ring. */
    history: SessionHistory = SessionHistory.NONE,
    /** Today is on screen (resumed): only then does a sync's end start live heart rate ([autoLive]). */
    todayVisible: StateFlow<Boolean> = MutableStateFlow(false),
    /** The wearer's Stop on their heart-rate measure held live heart rate off until the next sync (for Connection details). */
    onLiveHeld: () -> Unit = {},
) {
    /** The switch on and the app not in front, now ([SessionHistory.disconnectAfterSync]). */
    private val disconnectAfterSync: () -> Boolean = history.disconnectAfterSync

    /** Routes every frame; register a handler here to receive an opcode. */
    val dispatcher = FrameDispatcher(log)

    /** The ring's battery and status, from its descriptors. */
    val deviceStatus = DeviceStatusModel(scope, monotonicMillis)

    /** Keeps what the ring measures live: each descriptor's steps and skin temperature, each measure's reading. */
    val liveReadings = LiveReadings(history.live, scope, history.wallClock, history.zone, log)

    /** Who holds the link: the sync and the live measure each start only by claiming it, so never both. */
    private val linkOwner = LinkOwner()

    /** Whether a status query waits for its answer: the drain's first open waits for it (or 2 s). */
    private val statusQueries = StatusQueries(monotonicMillis)

    /** The live heart-rate / SpO₂ measure: writes through the link, reads the `0x15` frames; none starts during a sync. */
    val liveMeasure: LiveMeasureController = LiveMeasureController(
        send = ::measureSend,
        scope = scope,
        monotonicMillis = monotonicMillis,
        owner = linkOwner,
        wallClock = history.wallClock,
        onMeasured = liveReadings::onMeasured,
    )

    /** The history frames: each page stored, then acknowledged; the sync answer and end report passed to the drain. */
    val historyPages = HistoryPages(history.store, link::acknowledge, scope, history.wallClock, log, monotonicMillis)

    /** The sync log and what is stored, kept across launches: read at the session's start, written after each sync. */
    val syncRecords = SyncRecords(
        store = history.store,
        zone = history.zone,
        firmware = { link.info.value.firmware.version.takeIf(String::isNotEmpty) },
        log = log,
    )

    /** Sync now: drains the ring's history into the store, then disconnects when the switch says so. Never during a measure. */
    val sync: HistoryDrainController = HistoryDrainController(
        link = link,
        connect = ::connect,
        pages = historyPages,
        store = history.store,
        wallClock = history.wallClock,
        monotonicMillis = monotonicMillis,
        disconnectAfterSync = history.disconnectAfterSync,
        scope = scope,
        log = log,
        owner = linkOwner,
        yieldAutoThen = liveMeasure::yieldAutoThen,
        awaitStatusQuiet = statusQueries::awaitQuiet,
        nightWindow = { triggers?.nightWindow()?.window },
        record = syncRecords::record,
        faults = history.faults,
        afterCommit = history.afterCommit,
    )

    /**
     * The automatic syncs — on link-up, on the cadence while the link is held, the catch-up after
     * the night — or null when the session was given nothing to drive them with (the E8 sessions).
     */
    val triggers: SyncTriggers? = history.triggers?.let { sources ->
        SyncTriggers(
            sync = sync,
            linkState = link.state,
            isMeasuring = liveMeasure.isMeasuring,
            sources = sources,
            wallClock = history.wallClock,
            disconnectAfterSync = history.disconnectAfterSync,
            scope = scope,
            log = log,
            disconnect = link::disconnect,
            takeUserLinkUp = ::takeUserLinkUp,
            autoMeasuring = { liveMeasure.state.value.let { it.mode != null && it.auto } },
            disconnectSwitch = history.disconnectSwitch,
        )
    }

    /** Live heart rate on Today after each sync's end (or a link-up with no sync due), never in the night; stands down for any sync. */
    val autoLive = AutoLive(
        measure = liveMeasure,
        sync = sync.state,
        todayVisible = todayVisible,
        nightQuiet = { triggers?.nightQuietNow() == true },
        scope = scope,
        log = log,
        linkState = link.state,
        linkUpSkips = triggers?.skips ?: MutableStateFlow(emptyList()),
        onCharger = { deviceStatus.state.value.onCharger },
        onUserHold = onLiveHeld,
    )

    /** The idle `d0 00 00` keepalive and the status refresh after a measure; paused for a whole sync. */
    val keepalive = KeepaliveTicker(
        send = { command ->
            statusQueries.onQuery() // the keepalive writes only the status query
            link.send(command)
        },
        scope = scope,
        linkState = link.state,
        isMeasuring = liveMeasure.isMeasuring,
        batteryReadings = { deviceStatus.state.value.batteryReadings },
        log = log,
        isSyncing = sync.isSyncing,
    )

    /** Where the link stands. */
    val state: StateFlow<LinkState> get() = link.state

    /** The app's own timings of this link's connections. */
    val timer = ConnectionTimer(monotonicMillis)

    private val teardownsFlow = MutableStateFlow(SessionTeardowns())

    /** The torn-down connections seen so far. */
    val teardowns: StateFlow<SessionTeardowns> = teardownsFlow.asStateFlow()

    private val started = AtomicBoolean(false)

    /** The switch closed the link because the user left (or a sync was running then): their return connects it again. */
    private val reconnectOnReturn = AtomicBoolean(false)

    /** The phone's wall clock, for [leaveEvents]. */
    private val wallClock: () -> Instant = history.wallClock

    /** A close of the leave-close is queued on the link and may not have settled yet; read by the return. */
    private val closeQueued = AtomicBoolean(false)

    private val leaveEventsFlow = MutableStateFlow<List<LeaveEvent>>(emptyList())

    /** What the switch did because the user left, oldest first (the last [LEAVE_EVENTS_KEPT]), for Connection details. */
    val leaveEvents: StateFlow<List<LeaveEvent>> = leaveEventsFlow.asStateFlow()

    /** Keeps the link closed while the user is away ([onAppLeft]); cancelled when they come back. */
    private val awayGuard = AtomicReference<Job?>(null)

    /** Orders the guard's close against the user's return. */
    private val awayLock = Any()

    /**
     * The connection attempt the user asked for ([connect]), or null: taken at that attempt's
     * link-up ([takeUserLinkUp]), and dropped when the attempt ends without one ([settleUserLinkUp]).
     */
    private val userLinkUp = AtomicReference<UserLinkUp?>(null)

    init {
        // Descriptors and 0x50 frames also answer a status query (PROTOCOL.md §4).
        // A descriptor's step bucket can confirm the wearer is up, ending the night's quiet.
        // Its steps and skin temperature are kept (liveReadings).
        dispatcher.register(DESCRIPTOR) { deviceStatus.onDescriptor(it); statusQueries.onAnswer(); triggers?.onDescriptor(it); liveReadings.onDescriptor(it) }
        dispatcher.register(DESCRIPTOR_RESPONSE) { deviceStatus.onDescriptor(it); statusQueries.onAnswer(); triggers?.onDescriptor(it); liveReadings.onDescriptor(it) }
        dispatcher.register(LIVE_SAMPLE, liveMeasure::onFrame)
        dispatcher.register(MODE_REPLY, liveMeasure::onModeReply)
        dispatcher.ignore(HEARTBEAT)
        dispatcher.ignore(STATUS_REPLY)
        // Here, at construction: routes are fixed by the first frame dispatched.
        HistoryPages.OPCODES.forEach { opcode ->
            if (opcode == END_OF_HISTORY) {
                dispatcher.register(opcode) { historyPages.onFrame(it); statusQueries.onAnswer() }
            } else {
                dispatcher.register(opcode, historyPages::onFrame)
            }
        }
    }

    /** Starts the collections. Calling it again does nothing: the session collects each flow once. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { link.frames.collect { dispatcher.dispatch(it) } }
        scope.launch { syncRecords.load() }
        keepalive.start()
        triggers?.start()
        autoLive.start()
        scope.launch {
            link.teardowns.collect { teardown ->
                teardownsFlow.update {
                    SessionTeardowns(count = it.count + 1, last = teardown, undeliveredFrames = it.undeliveredFrames + teardown.undeliveredFrames)
                }
                sync.onTeardown(teardown)
                liveMeasure.onLinkLost()
            }
        }
        // `state` is a StateFlow, so this is not a second collector of anything single-collector.
        scope.launch {
            link.state.collect {
                timer.onState(it)
                settleUserLinkUp(it)
                // The link writes its own d0 right after its auth reply (PORTING.md D-257).
                if (it == LinkState.Authenticated) statusQueries.onQuery()
                if (it != LinkState.Authenticated) liveMeasure.onLinkLost()
            }
        }
    }

    /**
     * The user left the app: with "Disconnect after syncing" [switchOn] (and not a configuration
     * change), the link is closed now in whatever state it is — up, still coming up, or retrying
     * after a drop ([closableWhileAway]) — a running measure stopped first, as the user's own
     * Disconnect does. A running sync is left to its pause; its end closes the link.
     *
     * The close is not a one-time look: until the user comes back ([onAppReturned]) a guard keeps
     * the link closed. Whenever no sync runs and the link is anything but at rest, it is closed again
     * — a sync that ended keeping the link (its commit returned while the app was in front), a
     * sync's end that found the link momentarily down, the link's own retry after a drop, a slow
     * ring finishing its auth. A sync (the night's catch-up) runs untouched: its own end closes the
     * link. Each close is kept in [leaveEvents] for Connection details. A link the user had closed
     * themselves before leaving is at rest, so nothing is closed and their return reconnects nothing.
     */
    fun onAppLeft(switchOn: Boolean, changingConfigurations: Boolean) {
        if (!SyncLifecycle.closesOnLeaving(switchOn, changingConfigurations)) return
        val syncing = sync.isSyncing.value
        val stateBeforeClose = link.state.value
        val closed = !syncing && closeWhileAway(LeaveEvent.Kind.CLOSED_ON_LEAVING)
        // The switch closed it because the user left: it comes back with them ([onAppReturned]).
        // Only ever raised here: a second leave (nothing left to close) must not clear an earlier one's debt.
        if (closed || syncing) reconnectOnReturn.set(true)
        val guard = scope.launch {
            val guardJob = coroutineContext.job
            var syncSeen = syncing
            // Closed once per time the link leaves rest: a close the link has not acted on yet is not a second event.
            var closedSinceRest = false
            // The leave's own close is queued: until the link acts on it the state still reads as it did, which is no new link-up.
            var staleState: LinkState? = if (closed) stateBeforeClose else null
            combine(link.state, sync.isSyncing) { state, running -> state to running }.collect { (state, running) ->
                if (running) {
                    syncSeen = true
                    return@collect
                }
                if (!state.closableWhileAway) {
                    closedSinceRest = false
                    staleState = null
                    return@collect
                }
                // By kind, not value: a Reconnecting whose attempt counter moved is still the state the close found.
                if (staleState != null && state::class == staleState!!::class) return@collect
                staleState = null
                // The guard runs off the main thread: under the lock the user's return ([onAppReturned]) either
                // already cancelled it (it does nothing) or waits for this close, so a close never lands after the return.
                synchronized(awayLock) {
                    if (!guardJob.isActive) return@collect
                    // The switch and the app's place read again: a guard is never meant to close a link in front.
                    if (!disconnectAfterSync()) return@collect
                    // A close already queued shows the state it found until the link processes it: not a second close.
                    if (closedSinceRest) return@collect
                    val kind = if (syncSeen) LeaveEvent.Kind.CLOSED_AFTER_SYNC else LeaveEvent.Kind.FOUND_UP_WHILE_AWAY
                    syncSeen = false
                    closeWhileAway(kind)
                    closedSinceRest = true
                    reconnectOnReturn.set(true)
                }
            }
        }
        awayGuard.getAndSet(guard)?.cancel()
    }

    /**
     * The user came back to the app: the guard [onAppLeft] started stops, and a link "Disconnect
     * after syncing" closed because they left (or a sync running then) connects again —
     * automatically, so the link-up's own rules apply. A link the user had closed themselves before
     * leaving stays closed.
     */
    fun onAppReturned() {
        val reconnect = synchronized(awayLock) {
            awayGuard.getAndSet(null)?.cancel()
            reconnectOnReturn.getAndSet(false)
        }
        if (!reconnect) return
        // Taken before any early return: the return settles the queued close either way.
        val closePending = closeQueued.getAndSet(false)
        // A paused sync the activity's start resumed connects the ring itself: one connect, its own.
        if (sync.isSyncing.value) return
        // A close of ours may still be queued on the link (the state shows it up until it settles to
        // Idle); the connect is queued behind it. A link up with no close of ours pending is left alone.
        if (closePending || link.state.value == LinkState.Idle) {
            noteLeaveEvent(LeaveEvent.Kind.RECONNECTED_ON_RETURN)
            reconnect()
        }
    }

    /** Closes the link if it is anything but at rest, and keeps [kind] for Connection details; false when there was nothing to close. */
    private fun closeWhileAway(kind: LeaveEvent.Kind): Boolean {
        if (!link.state.value.closableWhileAway) return false
        close()
        noteLeaveEvent(kind)
        return true
    }

    private fun close() {
        closeQueued.set(true)
        liveMeasure.stopForClose()
        link.disconnect()
    }

    private fun noteLeaveEvent(kind: LeaveEvent.Kind) {
        val event = LeaveEvent(wallClock(), kind)
        leaveEventsFlow.update { (it + event).takeLast(LEAVE_EVENTS_KEPT) }
        log("leave-close: ${kind.name.lowercase()}")
    }

    /**
     * The link holds a connection, is making one, or will make one on its own (a retry after a
     * drop, a standing connection waiting for the ring): "Disconnect after syncing" closes it while
     * the user is away. At rest: idle, Bluetooth off, a failed pairing (never retried on its own),
     * and a pairing in progress (Android's prompt is the user's, not something to cut). Every state
     * is listed, so a new one must be placed here.
     */
    private val LinkState.closableWhileAway: Boolean
        get() = when (this) {
            LinkState.Connecting, LinkState.Discovering, LinkState.Preparing, LinkState.Authenticating,
            LinkState.NotStreaming, LinkState.Authenticated, is LinkState.Reconnecting, LinkState.WaitingForRing,
            LinkState.BondLostSuspected -> true
            LinkState.Idle, LinkState.BluetoothOff, is LinkState.PairingFailed, LinkState.PairingNeeded -> false
        }

    /**
     * The user's Sync now (the Ring tab, Today's pull to refresh): the automatic heart-rate measure
     * stands down first — a sync never starts while a measure runs — then the sync, in one step
     * ([HistoryDrainController.syncNow]). A measure the user started is left alone, and the sync then
     * refuses. False when no sync started.
     */
    fun syncNow(): Boolean = sync.syncNow()

    /**
     * Every write the live measure makes goes through here (internal: the tests drive it directly).
     * A measure coroutine can be past its cancellation check when a sync claims the link, makes the
     * measure stand down and opens its drain; its write must then never reach the ring, since a
     * status query answered with `0x50` reads as the end of the history. So the status query is
     * marked outstanding first, then the claim is read: either the sync's wait for status answers
     * sees the query (and the open waits for its answer or 2 s), or this write sees the sync's
     * claim and is refused. The measure it belongs to has already ended (the stand-down), so the
     * refusal ends nothing and shows nothing. The refusal borrows [RefusalReason.HISTORY_UNSAFE]:
     * the history is mid-drain.
     */
    internal suspend fun measureSend(command: ByteArray): SendResult {
        if (command.contentEquals(Command.statusQuery)) statusQueries.onQuery()
        if (linkOwner.current?.kind == LinkOwner.Kind.SYNC) return SendResult.Refused(RefusalReason.HISTORY_UNSAFE)
        return link.send(command)
    }

    /**
     * The user asked for the link (Scan & connect, Try again, Sync now): starts collecting if not
     * yet started, then asks the link to connect. The link-up this brings is marked as the user's
     * ([takeUserLinkUp]), so the automatic syncs never close it on the throttle.
     */
    fun connect() {
        // An authenticated link brings no new link-up: nothing to mark.
        val now = link.state.value
        if (now != LinkState.Authenticated) userLinkUp.set(UserLinkUp(requestedIn = now))
        connectLink()
    }

    /**
     * The remembered ring's automatic reconnect (the screen opening at launch): as [connect], but
     * the link-up is nobody's request, so it drops any earlier user mark.
     */
    fun reconnect() {
        userLinkUp.set(null)
        connectLink()
    }

    /**
     * Whether the link-up happening now is one the user asked for; the mark is taken, so a later
     * link-up the link makes on its own (after a drop) is automatic again. Read by the automatic
     * syncs at each link-up.
     */
    fun takeUserLinkUp(): Boolean = userLinkUp.getAndSet(null) != null

    /**
     * Ends the user's mark with the attempt it was set for (every exit releases what the start
     * set): the link back at rest — idle, reconnecting, pairing failed, Bluetooth off — after the
     * attempt got under way, or at a resting state other than the one [connect] was called in,
     * means it ended without a link-up the automatic syncs took (it failed, dropped, or its
     * `Authenticated` was conflated away before they saw it). The link's own next reconnect is then
     * automatic. The state [connect] was called in, seen before the link moved, is not an end:
     * the link changes state on its own event loop, after [connect] returns.
     */
    private fun settleUserLinkUp(state: LinkState) {
        userLinkUp.updateAndGet { mark ->
            when {
                mark == null -> null
                state == LinkState.Authenticated -> mark // the automatic syncs take it at this link-up
                state.comingUp -> mark.copy(underway = true)
                mark.underway || state != mark.requestedIn -> null
                else -> mark
            }
        }
    }

    /** A connection attempt the user asked for: the state the link was in when asked, and whether it has moved on since. */
    private data class UserLinkUp(val requestedIn: LinkState, val underway: Boolean = false)

    /**
     * The link is opening a connection, or holds one the ring's first data frame can still move on
     * to [LinkState.Authenticated]. Every state is listed, so a new one must be placed here.
     */
    private val LinkState.comingUp: Boolean
        get() = when (this) {
            LinkState.Connecting, LinkState.Discovering, LinkState.PairingNeeded,
            LinkState.Preparing, LinkState.Authenticating, LinkState.NotStreaming -> true
            LinkState.Idle, is LinkState.PairingFailed, is LinkState.Reconnecting, LinkState.WaitingForRing,
            LinkState.BondLostSuspected, LinkState.BluetoothOff, LinkState.Authenticated -> false
        }

    private fun connectLink() {
        start()
        timer.onConnect()
        link.connect()
    }

    private companion object {
        /** How many [LeaveEvent]s are kept. */
        const val LEAVE_EVENTS_KEPT = 6

        /** Device-status descriptor, sent by the ring on its own (PROTOCOL.md §5.4). */
        const val DESCRIPTOR = 0x10

        /** The same descriptor as a response (PROTOCOL.md §5.4). */
        const val DESCRIPTOR_RESPONSE = 0x87

        /** Live sample, the response to the `95 00 00` poll. */
        const val LIVE_SAMPLE = 0x15

        /** The ring's heartbeat; `:ble` answers it with `91 00 00`. */
        const val HEARTBEAT = 0x11

        /** The answer to a `06 xx 00` mode write, `86 <status> <xor>` (PROTOCOL.md §4). */
        const val MODE_REPLY = 0x86

        /** Status replies, `81 …` (PROTOCOL.md §5.7); the link keeps the `81 00` challenge to itself. */
        const val STATUS_REPLY = 0x81

        /** The ring's `0x50` frame: the end of a history channel, or an answer to `d0 00 00` (PROTOCOL.md §4). */
        const val END_OF_HISTORY = 0x50
    }
}
