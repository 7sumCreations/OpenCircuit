package io.github.opencircuit.app

import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.data.PrefsSyncMarks
import io.github.opencircuit.app.sync.SyncLifecycle
import io.github.opencircuit.app.sync.SyncTriggerSources
import io.github.opencircuit.app.sync.learningNights
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepStore
import java.time.Duration
import java.time.ZoneId
import io.github.opencircuit.app.ring.RingViewModel
import io.github.opencircuit.app.session.RingSessionController
import io.github.opencircuit.app.sync.CommitResult
import io.github.opencircuit.app.sync.HistoryStore
import io.github.opencircuit.app.sync.SessionHistory
import io.github.opencircuit.app.sync.StoreHistory
import io.github.opencircuit.app.sync.StoredData
import io.github.opencircuit.app.sync.SyncEvidence
import io.github.opencircuit.app.sync.SyncFaultInjector
import io.github.opencircuit.app.sync.SyncReport
import io.github.opencircuit.store.SyncLogEntry
import io.github.opencircuit.ringkit.Command
import io.github.opencircuit.ringkit.CommitPlanner
import io.github.opencircuit.store.BlobStore
import io.github.opencircuit.store.HistoryJournal
import io.github.opencircuit.store.RawHistoryPages
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.time.ZoneOffset

/** The wall clock of every sync test: 2026-10-08T09:00:00Z at virtual time 0. */
internal val SYNC_TEST_EPOCH: Instant = Instant.parse("2026-10-08T09:00:00Z")

/** The ring's id in the store: its address, as the app keys it. */
internal const val TEST_RING_ID = "AA:BB:CC:DD:EE:FF"

/**
 * A [HistoryStore] over the real store that notes "commit returned" in the ring fake's own event
 * log ([note]) — so a test orders the commit against what the ring saw, even at the same virtual
 * instant. [failAppendsOf] makes the append of the matching pages throw (a full disk).
 */
internal class RecordingStore(private val real: HistoryStore, private val note: (String) -> Unit) : HistoryStore {
    var failAppendsOf: (ByteArray) -> Boolean = { false }

    /** Runs inside each append, before the page is written (a link drop while a page is being stored). */
    var duringAppend: suspend (ByteArray) -> Unit = {}

    override suspend fun append(page: ByteArray, receivedAt: Instant, drainId: Long?): Long {
        if (failAppendsOf(page)) throw IllegalStateException("disk full")
        duringAppend(page)
        return real.append(page, receivedAt, drainId)
    }

    /** How far each commit was told the sync drained the ring, in order. */
    val drained = CopyOnWriteArrayList<CommitPlanner.Drained>()

    /** What each commit was told the sync's channels delivered, in order. */
    val evidence = CopyOnWriteArrayList<SyncEvidence>()

    /** Runs in the sync, right after each commit returned (the user leaves while the link closes). */
    var afterCommit: suspend () -> Unit = {}

    override suspend fun commit(now: Instant, drained: CommitPlanner.Drained, keepGoing: () -> Boolean, evidence: SyncEvidence): CommitResult {
        this.drained += drained
        this.evidence += evidence
        val result = real.commit(now, drained, keepGoing, evidence)
        note("commit returned")
        afterCommit()
        return result
    }

    /** Makes the sync log's write throw (a full disk). */
    var failLogAppends: Boolean = false

    override suspend fun syncLog(): List<SyncLogEntry> = real.syncLog()

    /** Runs inside each sync-log write: after the sync's disconnect decision, before it is published as ended. */
    var duringLogAppend: suspend () -> Unit = {}

    override suspend fun appendSyncLog(entry: SyncLogEntry, now: Instant) {
        duringLogAppend()
        if (failLogAppends) throw IllegalStateException("disk full")
        real.appendSyncLog(entry, now)
    }

    override suspend fun storedData(): StoredData? = real.storedData()
}

/** One sync test's world: the real in-memory store, a ring fake, the session and the Ring screen's view model. */
internal class SyncWorld(
    val db: StoreDatabase,
    val ring: RingFake,
    val store: RecordingStore,
    val prefs: PrefsAppPrefs,
    val session: RingSessionController,
    val viewModel: RingViewModel,
    /** Every line the session logged, in order. */
    val logs: List<String>,
    private val nightsRead: NightsReadHook,
    private val logHook: LogHook,
) {
    val journal = HistoryJournal(db)
    val blobs = BlobStore(db)

    /**
     * Runs inside each read of the stored nights the automatic syncs make (a suspension point
     * between their busy check and their start): something that starts meanwhile, a measure, races them.
     */
    var duringNightsRead: suspend () -> Unit
        get() = nightsRead.run
        set(value) { nightsRead.run = value }

    /** Runs on each line the session logs, where it is logged: something that happens meanwhile races the caller. */
    var onLog: (String) -> Unit
        get() = logHook.run
        set(value) { logHook.run = value }
}

/** What [SyncWorld.onLog] runs; built before the session, so its log can reach it. */
internal class LogHook {
    @Volatile
    var run: (String) -> Unit = {}
}

/** What [SyncWorld.duringNightsRead] runs; built before the session, so the read can reach it. */
internal class NightsReadHook {
    @Volatile
    var run: suspend () -> Unit = {}
}

/**
 * Builds the session exactly as the app does (the session's history over the real store) and the
 * Ring screen's view model over it, on this test's virtual time. Close [SyncWorld.db] at the end.
 */
internal suspend fun TestScope.syncWorld(
    sleepPages: List<ByteArray>,
    endOfHistory: ByteArray? = RingFake.END_OF_HISTORY,
): SyncWorld = syncWorld { scope, now ->
    RingFake(scope, now, mapOf(Command.SYNC_CHANNEL_SLEEP to sleepPages), endOfHistory = endOfHistory)
}

/**
 * As [syncWorld], with the ring fake built by [makeRing] on the test's background scope and virtual
 * clock; [chunkRecords] and [insideChunk] are passed to the store's commit (a slow commit).
 */
internal suspend fun TestScope.syncWorld(
    chunkRecords: Int = CommitPlanner.CHUNK_RECORDS,
    insideChunk: suspend (Int) -> Unit = {},
    /** Build the automatic syncs too, as the app does; off for the tests that drive Sync now alone. */
    triggers: Boolean = false,
    /** The app's preferences file (share one between two worlds for a relaunch). */
    keyValues: InMemoryKeyValues = InMemoryKeyValues(),
    /** The phone's time zone. */
    zone: ZoneId = ZoneOffset.UTC,
    /** The wall clock at virtual time 0. */
    wallStart: Instant = SYNC_TEST_EPOCH,
    /** The store to build over (a relaunch shares one); a fresh in-memory one when null. */
    reuseDb: StoreDatabase? = null,
    /** The automatic syncs' time zone; [zone] when null (a test makes it throw). */
    triggerZone: (() -> ZoneId)? = null,
    /** The raw-page store's cap per ring (older firmware's `0x40` pages); the app's own when not set. */
    rawPagesKept: Int = RawHistoryPages.KEPT,
    /** The debug build's sync test action, as the debug app wires it; never cuts by default. */
    syncFaults: SyncFaultInjector = SyncFaultInjector.NONE,
    /** What runs after each committed sync, as the app's Health Connect write does; nothing by default. */
    afterCommit: (SyncReport) -> Unit = {},
    /** Today on screen (resumed), as the app's Today screen sets it; off by default. */
    todayVisible: StateFlow<Boolean> = MutableStateFlow(false),
    /** The app in front, as the activity sets it; off by default (the switch then acts at once). */
    appInForeground: StateFlow<Boolean> = MutableStateFlow(false),
    /** Called when the wearer's Stop holds live heart rate off, as the app's Connection details line is noted. */
    onLiveHeld: () -> Unit = {},
    makeRing: (CoroutineScope, () -> Long) -> RingFake,
): SyncWorld {
    // Queries on the test's own scheduler: none is still running on a real thread when the test
    // moves virtual time on (the drain's quiet timer would otherwise race the store).
    val db = reuseDb ?: StoreFactory.openInMemory(StandardTestDispatcher(testScheduler))
    val wall = { wallStart.plusMillis(testScheduler.currentTime) }
    val ring = makeRing(backgroundScope) { testScheduler.currentTime }
    val store = RecordingStore(StoreHistory({ db }, TEST_RING_ID, { zone }, chunkRecords, insideChunk, rawPagesKept = rawPagesKept), ring::note)
    val prefs = PrefsAppPrefs(keyValues)
    val logs = CopyOnWriteArrayList<String>()
    val nightsRead = NightsReadHook()
    val logHook = LogHook()
    // As the app's AppContainer.historyFor: the store's latest nights, the ring's marks in the preferences.
    val sources = if (triggers) {
        SyncTriggerSources(
            zone = triggerZone ?: { zone },
            storedNights = { nightsRead.run(); learningNights(db) },
            marks = PrefsSyncMarks(keyValues, TEST_RING_ID),
        )
    } else {
        null
    }
    val session = RingSessionController(
        ring,
        backgroundScope,
        monotonicMillis = { testScheduler.currentTime },
        log = { logs += it; logHook.run(it) },
        history = SessionHistory(
            store,
            wallClock = wall,
            // As the app's AppContainer.historyFor: the switch acts only once the app is not in front.
            disconnectAfterSync = { SyncLifecycle.disconnectAfterSync(prefs.disconnectAfterSync, appInForeground.value) },
            disconnectSwitch = { prefs.disconnectAfterSync },
            triggers = sources,
            zone = { zone },
            faults = syncFaults,
            afterCommit = afterCommit,
        ),
        todayVisible = todayVisible,
        onLiveHeld = onLiveHeld,
    )
    val viewModel = RingViewModel(sessionsOf(session), "Ring", backgroundScope, prefs = prefs, wallClock = wall, zone = { zone })
    return SyncWorld(db, ring, store, prefs, session, viewModel, logs, nightsRead, logHook)
}

/**
 * Stores one night per (onset, wake) pair through the real sleep store, keyed at the wake day's
 * local midnight in [zone] — as a staged night is.
 */
internal suspend fun SyncWorld.storeNights(zone: ZoneId, vararg nights: Pair<Instant, Instant>) {
    val store = SleepStore(db)
    for ((onset, wake) in nights) {
        val inBed = Duration.between(onset, wake)
        store.saveSleepSummary(
            SleepStaging.Summary(inBed = inBed, awake = Duration.ZERO, light = inBed, deep = Duration.ZERO, rem = Duration.ZERO),
            night = wake.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant(),
            inBedStart = onset,
            inBedEnd = wake,
            sleepOnset = onset,
            sleepWake = wake,
            now = wake,
            zone = zone,
        )
    }
}

/**
 * When each sync opened the sleep channel's first round: the app's `02 00 <cursor> 00 01 00`
 * writes, as the ring saw them. A sync that drains the channel in one round writes one.
 */
internal fun SyncWorld.sleepOpens(): List<Long> =
    ring.writes.filter { it.hex.length == 18 && it.hex.startsWith("02") && it.hex.endsWith("000100") }.map { it.atMillis }

/** A ring holding [pages] on the sleep channel and nothing on the all-day one; both end with `0x50`. */
internal fun ringWith(pages: List<ByteArray>, endOfHistory: ByteArray? = RingFake.END_OF_HISTORY): (CoroutineScope, () -> Long) -> RingFake =
    { scope, now ->
        RingFake(scope, now, mapOf(Command.SYNC_CHANNEL_SLEEP to pages, Command.SYNC_CHANNEL_ALL_DAY to emptyList()), endOfHistory = endOfHistory)
    }

/** A worn `0x10` descriptor whose quarter-hour step bucket (`[4:6]`) holds 42 steps: the wearer is walking. */
internal val walkingDescriptor: ByteArray get() = hex("10420200002a0140013e000000000fa100ff00")
