package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.details.DetailsInput
import io.github.opencircuit.app.details.DetailsSources
import io.github.opencircuit.app.details.ConnectionDetailsPresenter
import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.app.details.SaveLog
import io.github.opencircuit.app.ring.RingViewModel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every save the wearer makes on the Sleep tab (a night edit, a nap added, a nap edited, a rating)
 * leaves ONE line in Connection details and in the text Copy puts on the clipboard: the kind and
 * the phone's local time, nothing else. The line for a save that Health Connect is to hold says so
 * when the switch was off ("queued for Health Connect"). Both surfaces are read here, and neither
 * ever carries a value: not the rating, not a duration, not a time of the night.
 */
class SleepDiagnosticsLinesTest {

    // A phone two hours ahead of UTC: the lines must read local time, not UTC.
    private val zone = ZoneOffset.ofHours(2)
    private val at = Instant.parse("2026-12-06T12:05:00Z")

    private fun details(vararg saves: SaveEvent) = ConnectionDetailsPresenter.present(DetailsInput(zone = zone, saves = saves.toList()))

    private fun row(ui: io.github.opencircuit.app.details.ConnectionDetailsUi): String = ui.rows.single { it.label == "Edits saved" }.value

    @Test
    fun eachKindOfSaveIsOneLineWithItsKindAndItsLocalTime() {
        val ui = details(
            SaveEvent(SaveKind.NIGHT_EDITED, at),
            SaveEvent(SaveKind.NAP_ADDED, at.plusSeconds(60)),
            SaveEvent(SaveKind.NAP_EDITED, at.plusSeconds(120)),
            SaveEvent(SaveKind.RATED, at.plusSeconds(180)),
        )

        assertEquals(
            "2026-12-06 14:08 · sleep rated; 2026-12-06 14:07 · nap edited; 2026-12-06 14:06 · nap added; 2026-12-06 14:05 · night edit saved",
            row(ui),
            "newest first, local time",
        )
    }

    @Test
    fun aSaveMadeWithTheSwitchOffSaysItIsQueuedForHealthConnect() {
        val ui = details(
            SaveEvent(SaveKind.NIGHT_EDITED, at, queuedForHealth = true),
            SaveEvent(SaveKind.NAP_ADDED, at.plusSeconds(60), queuedForHealth = true),
        )

        assertEquals(
            "2026-12-06 14:06 · nap added, queued for Health Connect; 2026-12-06 14:05 · night edit saved, queued for Health Connect",
            row(ui),
        )
    }

    @Test
    fun withNoSaveTheRowSaysSo() {
        assertEquals("none since the app started", row(details()))
    }

    @Test
    fun copyCarriesTheSameLines() {
        val ui = details(SaveEvent(SaveKind.NIGHT_EDITED, at, queuedForHealth = true), SaveEvent(SaveKind.RATED, at.plusSeconds(60)))

        assertTrue("Edits saved: 2026-12-06 14:06 · sleep rated; 2026-12-06 14:05 · night edit saved, queued for Health Connect" in ui.copyText, ui.copyText)
    }

    @Test
    fun noLineCarriesAValue() {
        // A rating of 7 saved at 14:07: the line has the date and time and the words, and no other digit.
        val line = row(details(SaveEvent(SaveKind.RATED, Instant.parse("2026-12-06T12:07:00Z"))))

        assertEquals("2026-12-06 14:07 · sleep rated", line)
        assertFalse(Regex("""\b7\b""").containsMatchIn(line.replace("14:07", "")), "the rating never appears: $line")
    }

    @Test
    fun theLogKeepsTheLastTwentySavesNewestLast() {
        val log = SaveLog()
        repeat(25) { log.record(SaveEvent(SaveKind.RATED, at.plusSeconds(it * 60L))) }

        val kept = log.saves.value
        assertEquals(20, kept.size)
        assertEquals(at.plusSeconds(5 * 60L), kept.first().at)
        assertEquals(at.plusSeconds(24 * 60L), kept.last().at)
    }

    @Test
    fun aSaveReachesTheScreenAndCopyThroughTheRingViewModel() = runTest {
        val log = SaveLog()
        val viewModel = RingViewModel(sessions = null, title = "Ring", scope = backgroundScope, details = DetailsSources(saves = log.saves), zone = { zone })
        runCurrent()
        assertEquals("none since the app started", viewModel.uiState.value.details.rows.single { it.label == "Edits saved" }.value)

        log.record(SaveEvent(SaveKind.NAP_EDITED, at))
        runCurrent()

        val shown = viewModel.uiState.value.details
        assertEquals("2026-12-06 14:05 · nap edited", shown.rows.single { it.label == "Edits saved" }.value)
        assertTrue("Edits saved: 2026-12-06 14:05 · nap edited" in shown.copyText)
    }
}
