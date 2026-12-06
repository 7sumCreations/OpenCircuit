package io.github.opencircuit.app.details

import io.github.opencircuit.app.connect.PairingOutcome
import io.github.opencircuit.app.live.LiveMode
import io.github.opencircuit.app.live.MeasureEvidence
import io.github.opencircuit.app.session.ConnectionTimings
import io.github.opencircuit.app.session.DispatchCounts
import io.github.opencircuit.app.session.LeaveEvent
import io.github.opencircuit.app.session.SessionTeardowns
import io.github.opencircuit.app.sync.AutoSyncSkip
import io.github.opencircuit.app.sync.AutoSyncSkipReason
import io.github.opencircuit.app.sync.AutoSyncTrigger
import io.github.opencircuit.ble.AddressType
import io.github.opencircuit.ble.LinkDiagnostic
import io.github.opencircuit.ble.LinkInfo
import io.github.opencircuit.ble.RememberedRing
import io.github.opencircuit.ble.ScanDiagnostic
import io.github.opencircuit.ringkit.HistoryDrainPlan.TeardownReason
import io.github.opencircuit.store.SyncLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One line of the card: a label and its value, both plain text. */
data class DetailRow(val label: String, val value: String)

/** Everything the Connection details card shows, and the text Copy puts on the clipboard. */
data class ConnectionDetailsUi(
    /** The collapsed card: a few rows, the address and the ring's name masked. */
    val summary: List<DetailRow>,
    /** Every row with its full value: shown only when the card is expanded. */
    val rows: List<DetailRow>,
    /** The last advertisement decoded, full values: shown only when expanded. */
    val advertisement: List<DetailRow>,
    /** The link's diagnostics, oldest first, as the link wrote them; "not available" when it keeps none. */
    val diagnostics: List<String>,
    /** What Copy puts on the clipboard: every row and line, the address and the name masked. */
    val copyText: String,
    /** The sync log, newest sync first, one line per sync and per channel: shown only when expanded. */
    val syncLog: List<String> = emptyList(),
)

/** What the card reads beyond the ring's session: the pairing sheet's outcome and the scanner's last match. */
data class DetailsSources(
    val pairingOutcome: StateFlow<PairingOutcome?> = MutableStateFlow(null),
    /** `(scanner as? ScanDiagnostics)?.lastMatch`, or null when the scanner keeps none. */
    val scanMatch: StateFlow<ScanDiagnostic?>? = null,
    /** The store's size and counts, read again as readings are written ([StorageSource]); null: no store. */
    val storage: Flow<StorageOutcome>? = null,
    /** What the wearer saved on the Sleep tab since the app started ([SaveLog.saves]). */
    val saves: Flow<List<SaveEvent>> = flowOf(emptyList()),
    /** Refused Measure taps and the held live heart rate since the app started ([LiveEventLog.all]). */
    val liveEvents: Flow<List<LiveEvent>> = flowOf(emptyList()),
)

/** One moment's inputs to the card. Null means the surface is absent ("not available"). */
data class DetailsInput(
    val ring: RememberedRing? = null,
    val info: LinkInfo? = null,
    val timings: ConnectionTimings? = null,
    val counts: DispatchCounts? = null,
    val teardowns: SessionTeardowns? = null,
    /** The link's diagnostics; null when the link does not keep them. */
    val diagnostics: List<LinkDiagnostic>? = null,
    val pairing: PairingOutcome? = null,
    /** Whether a scanner keeps its last match at all. */
    val scanKept: Boolean = false,
    val scan: ScanDiagnostic? = null,
    val scanToSelectedMillis: Long? = null,
    /** What the ring sent during the running or the last live measure; null before the first. */
    val lastMeasure: MeasureEvidence? = null,
    /** The ring's sync log, oldest first; null when there is no ring session. */
    val syncLog: List<SyncLogEntry>? = null,
    /** The automatic syncs that did not run this session, oldest first; null when the session runs none. */
    val autoSyncSkips: List<AutoSyncSkip>? = null,
    /** What "Disconnect after syncing" did because the user left the app, oldest first; null when there is no ring session. */
    val leaveEvents: List<LeaveEvent>? = null,
    /** The phone's time zone, for the skips' times and the stored days. */
    val zone: ZoneId = ZoneOffset.UTC,
    /** The store's size and counts; null before the first read or with no store. */
    val storage: StorageReport? = null,
    /** True while the card is expanded, so a missing count is "counting…" rather than "not available". */
    val storageAsked: Boolean = false,
    /** The kind (an exception class name, never a message) of the failure that kept the last count from being made. */
    val storageFailure: String? = null,
    /** What the wearer saved on the Sleep tab since the app started, oldest first. */
    val saves: List<SaveEvent> = emptyList(),
    /** Refused Measure taps and the held live heart rate since the app started, oldest first. */
    val liveEvents: List<LiveEvent> = emptyList(),
)

/**
 * The Connection details card: the phone is never on a cable, so this is where the owner reads how
 * the link came up. Every value is read from a field and worded here; nothing prints a `:ble`
 * value's `toString`. The link's diagnostics are shown as the link wrote them, never parsed: their
 * words may change.
 *
 * Privacy: the address, and the ring's name (which ends with the last two bytes of the address),
 * are masked in [ConnectionDetailsUi.summary] and in [ConnectionDetailsUi.copyText]; the Copy text
 * is also scrubbed of the address and the name's suffix wherever they appear, and carries only the
 * length of advertised payloads, not their bytes. The full values show only when the card is
 * expanded.
 */
object ConnectionDetailsPresenter {

    fun present(input: DetailsInput): ConnectionDetailsUi {
        val full = rows(input, masked = false)
        val masked = rows(input, masked = true)
        val diagnostics = diagnosticLines(input)
        val advertisementFull = advertisement(input, masked = false)
        val syncLog = SyncLogLines.lines(input.syncLog)
        val copy = buildString {
            appendLine("OpenCircuit connection details")
            masked.forEach { appendLine("${it.label}: ${it.value}") }
            appendLine()
            appendLine("Advertisement")
            advertisement(input, masked = true).forEach { appendLine("${it.label}: ${it.value}") }
            appendLine()
            appendLine("Link diagnostics")
            diagnostics.forEach { appendLine(it) }
            appendLine()
            appendLine("Sync log")
            syncLog.forEach { appendLine(it) }
        }
        val names = listOfNotNull(input.ring?.name, input.info?.firmware?.modelName, input.scan?.let { AdStructureParser.parse(it.rawScanRecord).localName })
        return ConnectionDetailsUi(
            summary = masked.filter { it.label in SUMMARY },
            rows = full,
            advertisement = advertisementFull,
            diagnostics = diagnostics,
            copyText = Privacy.scrub(copy, listOfNotNull(input.ring?.address, input.info?.mac), names),
            syncLog = syncLog,
        )
    }

    private fun rows(input: DetailsInput, masked: Boolean): List<DetailRow> {
        val ring = input.ring
        val info = input.info
        val timings = input.timings
        fun name(value: String?) = value?.takeIf(String::isNotEmpty)?.let { if (masked) Privacy.maskName(it) else it }
        return listOf(
            DetailRow("Ring", ring?.let { name(it.name) ?: "no name" } ?: NOT_AVAILABLE),
            DetailRow("Address", ring?.address?.let { if (masked) Privacy.maskAddress(it) else it } ?: NOT_AVAILABLE),
            DetailRow("Address type", ring?.addressType?.let(::addressType) ?: NOT_AVAILABLE),
            DetailRow("Firmware", info?.let(::firmware) ?: NOT_AVAILABLE),
            DetailRow("Model", info?.let { name(it.firmware.modelName) ?: NOT_READ } ?: NOT_AVAILABLE),
            DetailRow("MAC (auth)", info?.let { i -> i.mac?.let { if (masked) Privacy.maskAddress(it) else it } ?: NOT_READ } ?: NOT_AVAILABLE),
            DetailRow("ATT MTU", info?.attMtu?.toString() ?: NOT_AVAILABLE),
            DetailRow("History-safe", info?.historySafe?.let(::yesNo) ?: NOT_AVAILABLE),
            DetailRow("Bonded", info?.bonded?.let(::yesNo) ?: NOT_AVAILABLE),
            DetailRow("MAC mismatch", info?.macMismatch?.let(::yesNo) ?: NOT_AVAILABLE),
            DetailRow("Scan → selected", input.scanToSelectedMillis?.let(::duration) ?: NOT_MEASURED),
            DetailRow("Connect → authenticated", timings?.connectToAuthenticatedMillis?.let(::duration) ?: NOT_MEASURED),
            DetailRow("Reconnect wait (last)", timings?.reconnectWaitMillis?.let(::duration) ?: NOT_MEASURED),
            DetailRow("Pairing prompt", timings?.let(::pairingPrompt) ?: NOT_AVAILABLE),
            DetailRow("Pairing sheet", pairingSheet(input.pairing)),
            DetailRow("Frames not handled", input.counts?.let { opcodeCounts(it.unhandled) } ?: NOT_AVAILABLE),
            DetailRow("Handler failures", input.counts?.let { opcodeCounts(it.handlerFailures) } ?: NOT_AVAILABLE),
            DetailRow("Connections torn down", input.teardowns?.let(::teardowns) ?: NOT_AVAILABLE),
            DetailRow("Last measure", input.lastMeasure?.let(::measure) ?: "none since the app started"),
            DetailRow("Last sync continuity", input.syncLog?.let(SyncLogLines::continuity) ?: NOT_AVAILABLE),
            DetailRow("Ring capacity", input.syncLog?.let(SyncLogLines::capacity) ?: NOT_AVAILABLE),
            DetailRow("Auto-sync skipped", input.autoSyncSkips?.let { autoSyncSkips(it, input.zone) } ?: NOT_AVAILABLE),
            DetailRow("Closed on leaving", input.leaveEvents?.let { leaveEvents(it, input.zone) } ?: NOT_AVAILABLE),
            DetailRow("Storage", storage(input)),
            DetailRow("Edits saved", SaveLines.value(input.saves, input.zone)),
            DetailRow("Measure events", LiveEventLines.value(input.liveEvents, input.zone)),
        )
    }

    /** The Storage row: the latest failure's kind, else the count, else "counting…" once asked, else "not available". */
    private fun storage(input: DetailsInput): String = when {
        input.storageFailure != null -> "couldn't count the store (${input.storageFailure})"
        input.storage != null -> StorageLine.value(input.storage, input.zone)
        input.storageAsked -> "counting…"
        else -> NOT_AVAILABLE
    }

    /** The newest [SKIPS_SHOWN] skips, newest first: when, which sync, why, and whether the link was closed. */
    private fun autoSyncSkips(skips: List<AutoSyncSkip>, zone: ZoneId): String {
        if (skips.isEmpty()) return "none since the app started"
        val shown = skips.takeLast(SKIPS_SHOWN).reversed().joinToString("; ") { skip ->
            val time = CLOCK.format(skip.at.atZone(zone))
            "$time ${trigger(skip.trigger)}: ${reason(skip.reason)}" + if (skip.disconnected) ", link closed" else ""
        }
        val earlier = skips.size - SKIPS_SHOWN
        return if (earlier > 0) "$shown (+$earlier earlier)" else shown
    }

    /**
     * What "Disconnect after syncing" did because the user left, newest first, at the phone's local
     * time: the user's return reconnects the ring at once, so this is where a close shows afterwards.
     */
    private fun leaveEvents(events: List<LeaveEvent>, zone: ZoneId): String {
        if (events.isEmpty()) return "none since the app started"
        return events.reversed().joinToString("; ") { event ->
            val words = when (event.kind) {
                LeaveEvent.Kind.CLOSED_ON_LEAVING -> "closed the link when you left the app"
                LeaveEvent.Kind.CLOSED_AFTER_SYNC -> "closed the link when the sync running as you left ended"
                LeaveEvent.Kind.FOUND_UP_WHILE_AWAY -> "the link came up while you were away: closed it"
                LeaveEvent.Kind.RECONNECTED_ON_RETURN -> "you came back: reconnecting"
            }
            "${CLOCK.format(event.at.atZone(zone))} $words"
        }
    }

    private fun trigger(trigger: AutoSyncTrigger): String = when (trigger) {
        AutoSyncTrigger.LINK_UP -> "link-up"
        AutoSyncTrigger.CATCH_UP -> "catch-up after the night"
        AutoSyncTrigger.CADENCE -> "hourly sync"
    }

    private fun reason(reason: AutoSyncSkipReason): String = when (reason) {
        AutoSyncSkipReason.THROTTLED -> "last complete sync under 5 min ago"
        AutoSyncSkipReason.NIGHT_QUIET -> "night quiet"
        AutoSyncSkipReason.ALREADY_SYNCING -> "a sync was already running"
        AutoSyncSkipReason.MEASURING -> "a measure was running"
    }

    private fun advertisement(input: DetailsInput, masked: Boolean): List<DetailRow> {
        val scan = input.scan
            ?: return listOf(DetailRow("Advertisement", if (input.scanKept) "none seen since the app started" else NOT_AVAILABLE))
        val ad = AdStructureParser.parse(scan.rawScanRecord)
        fun payload(hex: String) = if (masked) "${hex.length / 2} bytes" else hex
        return listOfNotNull(
            DetailRow("Signal", "${scan.rssi} dBm"),
            DetailRow("Address type (scan)", addressType(scan.addressType)),
            DetailRow("Flags", ad.flags?.let { "0x" + hexByte(it) } ?: "none"),
            DetailRow("Services", ad.serviceUuids.joinToString(" · ").ifEmpty { "none" }),
            DetailRow("Service data", ad.serviceData.joinToString(" · ") { "${it.uuid}: ${payload(it.dataHex)}" }.ifEmpty { "none" }),
            DetailRow(
                "Manufacturer data",
                ad.manufacturerData.joinToString(" · ") { "0x" + hexByte(it.companyId ushr 8) + hexByte(it.companyId and 0xFF) + ": " + payload(it.dataHex) }
                    .ifEmpty { "none" },
            ),
            DetailRow("Tx power", ad.txPowerDbm?.let { "$it dBm" } ?: "none"),
            DetailRow(
                "Name (advertised)",
                ad.localName?.let { (if (masked) Privacy.maskName(it) else it) + if (ad.localNameComplete) "" else " (shortened)" } ?: "none",
            ),
            ad.otherTypes.takeIf { it.isNotEmpty() }?.let { types -> DetailRow("Other elements", types.joinToString(" · ") { "0x" + hexByte(it) }) },
            ad.problems.takeIf { it.isNotEmpty() }?.let { DetailRow("Problems", it.joinToString("; ")) },
        )
    }

    private fun diagnosticLines(input: DetailsInput): List<String> {
        val diagnostics = input.diagnostics ?: return listOf(NOT_AVAILABLE)
        if (input.ring == null) return listOf(NOT_AVAILABLE)
        if (diagnostics.isEmpty()) return listOf("none yet")
        return diagnostics.map { d -> "+${d.sinceConnectMillis} ms · ${d.event}" + if (d.detail.isEmpty()) "" else " · ${d.detail}" }
    }

    private fun firmware(info: LinkInfo): String {
        val fw = info.firmware
        if (fw.version.isEmpty()) return NOT_READ
        return listOfNotNull(fw.version, fw.generation.rawValue, fw.manufacturer.takeIf(String::isNotEmpty), fw.hardwareRevision?.let { "hardware $it" })
            .joinToString(" · ")
    }

    private fun pairingPrompt(t: ConnectionTimings): String = when {
        t.pairingNeededNow -> "showing now"
        t.pairingNeededMillis != null -> "seen for ${duration(t.pairingNeededMillis)}"
        t.pairingNeededSeen -> "seen"
        else -> "not seen"
    }

    private fun pairingSheet(outcome: PairingOutcome?): String = when (outcome) {
        null -> "not used since the app started"
        PairingOutcome.Approved -> "allowed"
        is PairingOutcome.Declined -> (if (outcome.resultCode == 0) "closed" else "refused") + " (result ${outcome.resultCode})"
        is PairingOutcome.Fallback -> "connected without it: ${outcome.reason.words}" + (outcome.resultCode?.let { " (result $it)" } ?: "")
    }

    /** Counts and the ring's answers only: never a reading (PORTING.md D-255). */
    private fun measure(e: MeasureEvidence): String {
        val mode = if (e.mode == LiveMode.HEART_RATE) "heart rate" else "SpO₂"
        val answers = e.modeReplies.joinToString(", ") { "0x" + hexByte(it) }.ifEmpty { "none" }
        return "$mode · mode answers $answers · resets ${e.resets} · live frames ${e.liveFrames}, not usable ${e.unusableFrames}"
    }

    private fun teardowns(t: SessionTeardowns): String {
        if (t.count == 0) return "0"
        val last = t.last?.reason?.let(::teardownReason) ?: "unknown"
        return "${t.count} · last: $last · ${t.undeliveredFrames} frames undelivered in all"
    }

    private fun teardownReason(reason: TeardownReason): String = when (reason) {
        TeardownReason.LINK_DROPPED -> "link dropped"
        TeardownReason.SESSION_REPLACED -> "session replaced"
        TeardownReason.SWITCHING_RING -> "switching ring"
        TeardownReason.USER_DISCONNECTED -> "user disconnected"
        TeardownReason.BACKGROUND_READ_ENDED -> "background read ended"
    }

    private fun opcodeCounts(counts: Map<Int, Int>): String =
        counts.toSortedMap().entries.joinToString(" · ") { "0x${hexByte(it.key)} × ${it.value}" }.ifEmpty { "none" }

    private fun addressType(type: AddressType): String = when (type) {
        AddressType.PUBLIC -> "public"
        AddressType.RANDOM -> "random"
    }

    private fun yesNo(value: Boolean) = if (value) "yes" else "no"

    /** "2.5 s" below a minute, "1 min 5 s" above; ASCII digits whatever the locale. */
    private fun duration(millis: Long): String {
        if (millis < 60_000) return "${millis / 1_000}.${(millis % 1_000) / 100} s"
        return "${millis / 60_000} min ${(millis % 60_000) / 1_000} s"
    }

    private fun hexByte(value: Int): String = "${HEX[(value ushr 4) and 0xF]}${HEX[value and 0xF]}"

    private const val HEX = "0123456789abcdef"
    private const val NOT_AVAILABLE = "not available"
    private const val NOT_MEASURED = "not measured"
    private const val NOT_READ = "not read yet"

    /** How many automatic-sync skips the row shows. */
    private const val SKIPS_SHOWN = 3

    /** A skip's time of day, in the phone's zone. */
    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    /** The rows the collapsed card shows. */
    private val SUMMARY = setOf("Ring", "Address", "ATT MTU", "Bonded")
}

/**
 * Masking for anything that leaves the user's own screen. A ring's address is its MAC; its
 * advertised name ends with the last two bytes of that MAC (`RingConn Gen2-XXXX`).
 */
object Privacy {
    private const val DOT = '•'

    /** The first byte kept, the rest masked: "AA:••:••:••:••:••". Anything not shaped like an address is masked whole. */
    fun maskAddress(address: String): String {
        val parts = address.split(':')
        if (parts.size != 6) return DOT.toString().repeat(address.length.coerceAtMost(17))
        return (listOf(parts[0]) + List(5) { "$DOT$DOT" }).joinToString(":")
    }

    /**
     * The name's last word masked: everything after the last '-', ' ' or '_' (the model prefix
     * stays readable); a name with no such separator keeps all but its last four characters.
     */
    fun maskName(name: String): String {
        val cut = name.indexOfLast { it == '-' || it == ' ' || it == '_' }
        val keep = if (cut in 0 until name.length - 1) cut + 1 else (name.length - 4).coerceAtLeast(0)
        return name.substring(0, keep) + DOT.toString().repeat(name.length - keep)
    }

    /**
     * [text] with every [addresses] entry (any case, with or without colons) and every name's
     * masked-away suffix (four characters or more, any case) replaced by dots.
     */
    fun scrub(text: String, addresses: List<String>, names: List<String>): String {
        var out = text
        for (address in addresses) {
            out = out.replace(address, maskAddress(address), ignoreCase = true)
            val bare = address.replace(":", "")
            if (bare.length >= 4) out = out.replace(bare, DOT.toString().repeat(bare.length), ignoreCase = true)
        }
        for (name in names) {
            val suffix = name.substring(maskName(name).indexOf(DOT).takeIf { it >= 0 } ?: name.length)
            if (suffix.length >= 4) out = out.replace(suffix, DOT.toString().repeat(suffix.length), ignoreCase = true)
        }
        return out
    }
}
