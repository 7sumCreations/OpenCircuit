package io.github.opencircuit.app.details

import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The saves the wearer made, worded for Connection details and Copy: one line per save with its
 * kind and the phone's local time, newest first. Never a value (no rating, no minutes, no times of
 * the night): what was saved, and when.
 */
internal object SaveLines {

    /** One line: "2026-12-06 14:05 · night edit saved". */
    fun line(event: SaveEvent, zone: ZoneId): String {
        val words = when (event.kind) {
            SaveKind.NIGHT_EDITED -> "night edit saved"
            SaveKind.NAP_ADDED -> "nap added"
            SaveKind.NAP_EDITED -> "nap edited"
            SaveKind.RATED -> "sleep rated"
            SaveKind.SCHEDULE_CHANGED -> "sleep schedule changed"
        }
        val queued = if (event.queuedForHealth) ", queued for Health Connect" else ""
        return "${WHEN.format(event.at.atZone(zone))} · $words$queued"
    }

    /** The Connection details row's value: every kept line, newest first, or the words for none. */
    fun value(events: List<SaveEvent>, zone: ZoneId): String =
        if (events.isEmpty()) "none since the app started" else events.reversed().joinToString("; ") { line(it, zone) }

    private val WHEN: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
}
