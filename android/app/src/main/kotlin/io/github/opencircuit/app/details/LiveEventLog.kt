package io.github.opencircuit.app.details

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What happened to a live measure the wearer asked for, or to the automatic live heart rate because
 * of them: a Measure tap the app refused (and why), or live heart rate held off after their Stop.
 * Never a value: the kind and the time are all a line says.
 */
enum class LiveEventKind {
    /** Measure heart rate tapped while a sync ran: refused. */
    HEART_RATE_REFUSED_SYNCING,

    /** Measure heart rate tapped with the ring not connected: refused. */
    HEART_RATE_REFUSED_NOT_CONNECTED,

    /** Measure SpO₂ tapped while a sync ran: refused. */
    SPO2_REFUSED_SYNCING,

    /** Measure SpO₂ tapped with the ring not connected: refused. */
    SPO2_REFUSED_NOT_CONNECTED,

    /** The wearer stopped their heart-rate measure: automatic live heart rate is held off until the next sync. */
    HEART_RATE_HELD,
}

/** One live event: its [kind] and when it happened. */
data class LiveEvent(val kind: LiveEventKind, val at: Instant)

/**
 * The live events since the app started, newest last, the last [kept] of them: what Connection
 * details and Copy say about refused Measure taps and the held live heart rate. In memory only.
 */
class LiveEventLog(private val kept: Int = KEPT) {
    private val events = MutableStateFlow<List<LiveEvent>>(emptyList())

    /** The events, oldest first. */
    val all: StateFlow<List<LiveEvent>> = events.asStateFlow()

    /** Notes an event. */
    fun record(event: LiveEvent) = events.update { (it + event).takeLast(kept) }

    private companion object {
        const val KEPT = 20
    }
}

/** The live events worded for Connection details and Copy: kind and the phone's local time, newest first. */
internal object LiveEventLines {

    /** One line: "2026-12-06 14:05 · heart-rate measure refused, a sync was running". */
    fun line(event: LiveEvent, zone: ZoneId): String {
        val words = when (event.kind) {
            LiveEventKind.HEART_RATE_REFUSED_SYNCING -> "heart-rate measure refused, a sync was running"
            LiveEventKind.HEART_RATE_REFUSED_NOT_CONNECTED -> "heart-rate measure refused, the ring was not connected"
            LiveEventKind.SPO2_REFUSED_SYNCING -> "SpO₂ measure refused, a sync was running"
            LiveEventKind.SPO2_REFUSED_NOT_CONNECTED -> "SpO₂ measure refused, the ring was not connected"
            LiveEventKind.HEART_RATE_HELD -> "live heart rate held until the next sync (stopped by you)"
        }
        return "${WHEN.format(event.at.atZone(zone))} · $words"
    }

    /** The Connection details row's value: every kept line, newest first, or the words for none. */
    fun value(events: List<LiveEvent>, zone: ZoneId): String =
        if (events.isEmpty()) "none since the app started" else events.reversed().joinToString("; ") { line(it, zone) }

    private val WHEN: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
}
