package io.github.opencircuit.app

import io.github.opencircuit.app.details.ConnectionDetailsPresenter
import io.github.opencircuit.app.details.DetailsInput
import io.github.opencircuit.app.details.LiveEvent
import io.github.opencircuit.app.details.LiveEventKind
import io.github.opencircuit.app.details.LiveEventLog
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Refused Measure taps and the held live heart rate leave one line each in Connection details and
 * its Copy text: the kind in words and the phone's local time, newest first, never a value.
 */
class LiveEventLinesTest {

    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val at = Instant.parse("2026-12-06T14:05:00Z") // 14:05 in London in December

    private fun row(events: List<LiveEvent>): String =
        ConnectionDetailsPresenter.present(DetailsInput(zone = zone, liveEvents = events)).rows.single { it.label == "Measure events" }.value

    @Test
    fun noEventsReadAsNoneSinceTheAppStarted() {
        assertEquals("none since the app started", row(emptyList()))
    }

    @Test
    fun eachKindHasItsOwnWords() {
        val words = LiveEventKind.entries.map { row(listOf(LiveEvent(it, at))) }
        assertEquals(
            listOf(
                "2026-12-06 14:05 · heart-rate measure refused, a sync was running",
                "2026-12-06 14:05 · heart-rate measure refused, the ring was not connected",
                "2026-12-06 14:05 · SpO₂ measure refused, a sync was running",
                "2026-12-06 14:05 · SpO₂ measure refused, the ring was not connected",
                "2026-12-06 14:05 · live heart rate held until the next sync (stopped by you)",
            ),
            words,
        )
    }

    @Test
    fun newestFirstOnScreenAndInCopy() {
        val log = LiveEventLog()
        log.record(LiveEvent(LiveEventKind.HEART_RATE_REFUSED_SYNCING, at))
        log.record(LiveEvent(LiveEventKind.HEART_RATE_HELD, at.plusSeconds(60)))
        val expected = "2026-12-06 14:06 · live heart rate held until the next sync (stopped by you); " +
            "2026-12-06 14:05 · heart-rate measure refused, a sync was running"
        assertEquals(expected, row(log.all.value))
        val copy = ConnectionDetailsPresenter.present(DetailsInput(zone = zone, liveEvents = log.all.value)).copyText
        assertTrue("Measure events: $expected" in copy, copy)
    }

    /**
     * The activity is Android code that never runs on the JVM, so the line that sends Today's refused
     * Measure taps to the log Connection details reads is checked on the source.
     */
    @Test
    fun todaysRefusedTapsReachTheLogConnectionDetailsReads() {
        val activity = java.io.File("src/main/kotlin/io/github/opencircuit/app/MainActivity.kt").readText()
        assertTrue("commands = todayCommands(container.ringSessions, refused = container::recordLiveEvent)," in activity)
        val container = java.io.File("src/main/kotlin/io/github/opencircuit/app/AppContainer.kt").readText()
        assertTrue("fun recordLiveEvent(kind: LiveEventKind) = liveEventLog.record(LiveEvent(kind, wallNow()))" in container)
    }

    @Test
    fun theLogKeepsOnlyTheLastTwenty() {
        val log = LiveEventLog()
        repeat(25) { log.record(LiveEvent(LiveEventKind.SPO2_REFUSED_SYNCING, at.plusSeconds(60L * it))) }
        assertEquals(20, log.all.value.size)
        assertEquals(at.plusSeconds(60L * 5), log.all.value.first().at)
    }
}
