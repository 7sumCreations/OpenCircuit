package io.github.opencircuit.app

import io.github.opencircuit.app.live.LiveMeasureState
import io.github.opencircuit.app.live.LiveMode
import io.github.opencircuit.app.today.MeasureButtonUi
import io.github.opencircuit.app.today.TodayInput
import io.github.opencircuit.app.today.TodayPresenter
import io.github.opencircuit.app.today.TodaySession
import io.github.opencircuit.app.today.TodayStored
import io.github.opencircuit.ble.LinkState
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.store.SyncLogEntry
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The hero's Measure heart rate button and the held live heart rate, as the presenter words them:
 * Measure while nothing or the automatic heart rate runs (a tap takes it over); Stop while the
 * wearer's own heart-rate measure runs; off with the existing reasons while a sync runs or the ring
 * is not connected; and, after the wearer's Stop, the hero saying in words that live heart rate is
 * off until the next sync.
 */
class TodayHeartRateMeasureTest {

    private val now: Instant = Instant.parse("2026-10-21T16:00:00Z")
    private val stored = TodayStored(
        heartRate = QuantitySample(MetricKind.HEART_RATE, Instant.parse("2026-10-21T13:00:00Z"), value = 62.0),
    )
    private val log = listOf(SyncLogEntry(startedAt = now.minusSeconds(3_660), finishedAt = now.minusSeconds(3_600), outcome = "COMPLETE"))

    private fun today(
        live: LiveMeasureState = LiveMeasureState(),
        syncing: Boolean = false,
        link: LinkState? = LinkState.Authenticated,
        held: Boolean = false,
    ) = TodayPresenter.present(
        TodayInput(stored, TodaySession(link = link, log = log, syncing = syncing, live = live, liveHeld = held), now, ZoneOffset.UTC),
    )

    @Test
    fun withNothingMeasuringTheButtonMeasures() {
        assertEquals(MeasureButtonUi(label = "Measure heart rate", enabled = true), today().hrMeasure)
    }

    @Test
    fun whileTheAutomaticHeartRateRunsATapTakesItOverSoTheButtonStillMeasures() {
        val ui = today(live = LiveMeasureState(mode = LiveMode.HEART_RATE, auto = true, newest = 70))
        assertEquals(MeasureButtonUi(label = "Measure heart rate", enabled = true), ui.hrMeasure)
    }

    @Test
    fun whileTheWearersOwnHeartRateMeasureRunsTheButtonReadsStop() {
        val ui = today(live = LiveMeasureState(mode = LiveMode.HEART_RATE, auto = false, newest = 70))
        assertEquals(MeasureButtonUi(label = "Stop", enabled = true, stops = true), ui.hrMeasure)
        assertEquals(MeasureButtonUi(label = "Measure", enabled = true), ui.spo2Measure, "the SpO₂ Stop is for an SpO₂ measure only")
    }

    @Test
    fun whileTheWearersSpO2RunsTheHeartRateButtonMeasuresAndTheSpO2OneStops() {
        val ui = today(live = LiveMeasureState(mode = LiveMode.SPO2, auto = false))
        assertEquals(MeasureButtonUi(label = "Measure heart rate", enabled = true), ui.hrMeasure)
        assertEquals(true, ui.spo2Measure.stops)
    }

    @Test
    fun whileASyncRunsTheButtonIsOffWithTheExistingReason() {
        assertEquals(MeasureButtonUi(label = "Measure heart rate", reason = "Available after sync"), today(syncing = true).hrMeasure)
    }

    @Test
    fun withTheRingNotConnectedTheButtonIsOffWithTheExistingReason() {
        assertEquals(MeasureButtonUi(label = "Measure heart rate", reason = "Connect the ring to measure"), today(link = LinkState.Idle).hrMeasure)
        assertEquals(MeasureButtonUi(label = "Measure heart rate", reason = "Connect the ring to measure"), today(link = null).hrMeasure)
    }

    @Test
    fun afterTheWearersStopTheHeroSaysLiveHeartRateIsOffUntilTheNextSync() {
        val ui = today(held = true)
        assertEquals("Live heart rate off until the next sync (you stopped it)", ui.heartRate.status)
        assertEquals("62", ui.heartRate.value, "the stored reading stays")
        assertEquals(MeasureButtonUi(label = "Measure heart rate", enabled = true), ui.hrMeasure, "a tap still measures")
    }

    @Test
    fun aSyncRunningSaysLiveComesAfterItEvenWhileHeld() {
        assertEquals("Live heart rate after sync", today(held = true, syncing = true).heartRate.status)
    }

    @Test
    fun aMeasureRunningShowsItsOwnStateNotTheHold() {
        val ui = today(held = true, live = LiveMeasureState(mode = LiveMode.HEART_RATE, auto = false, warmingUp = true))
        assertEquals("Live · warming up", ui.heartRate.status)
    }
}
