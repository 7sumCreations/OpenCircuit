package io.github.opencircuit.app

import io.github.opencircuit.app.details.ConnectionDetailsPresenter
import io.github.opencircuit.app.details.DetailsInput
import io.github.opencircuit.app.details.DetailsSources
import io.github.opencircuit.app.details.StorageOutcome
import io.github.opencircuit.app.details.StorageSource
import io.github.opencircuit.app.ring.RingAction
import io.github.opencircuit.app.ring.RingViewModel
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Storage row always says why it has no count: "not available" only when nobody asked (the card
 * is collapsed), "counting…" while the first count is under way, and the kind of failure — never a
 * message or a value — when the count could not be made. A store that is quiet after the card opens
 * still gets its first count.
 */
class StorageVisibilityTest {

    private fun row(input: DetailsInput) = ConnectionDetailsPresenter.present(input).rows.single { it.label == "Storage" }.value

    @Test
    fun theRowSaysCountingWhileAskedAndNothingHasArrivedAndNotAvailableWhenNotAsked() {
        assertEquals("not available", row(DetailsInput()))
        assertEquals("counting…", row(DetailsInput(storageAsked = true)))
    }

    @Test
    fun aFailureIsShownEvenWhenAnEarlierCountIsStillHeld() {
        val empty = io.github.opencircuit.store.StoreFootprint(
            rowsPerTable = linkedMapOf("stored_sample" to 0L),
            samplesPerKind = emptyMap(),
            firstSample = null,
            lastSample = null,
        )
        val earlier = io.github.opencircuit.app.details.StorageReport(fileBytes = 4_096L, footprint = empty)
        assertEquals(
            "couldn't count the store (IllegalStateException)",
            row(DetailsInput(storage = earlier, storageAsked = true, storageFailure = "IllegalStateException")),
            "the latest failure outranks an older count",
        )
    }

    @Test
    fun aFailedCountRendersItsKindOnly() {
        assertEquals(
            "couldn't count the store (IllegalStateException)",
            row(DetailsInput(storageAsked = true, storageFailure = "IllegalStateException")),
        )
    }

    @Test
    fun aFailingReadIsReportedByKindAndNeverByMessage() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val db = StoreFactory.openInMemory(io)
        db.close()
        val source = StorageSource({ db }, fileBytes = { 1L }, io = io)
        val seen = mutableListOf<StorageOutcome>()
        val collecting = launch { source.outcomes().collect { seen += it } }
        advanceTimeBy(5_000)
        runCurrent()
        collecting.cancel()

        val failed = seen.filterIsInstance<StorageOutcome.Failed>()
        assertTrue(failed.isNotEmpty(), "a failed count is reported, not swallowed: $seen")
        assertTrue(failed.all { it.reason.matches(Regex("[A-Za-z]+")) }, "a class name only: $failed")
    }

    @Test
    fun expandingOnAQuietStoreProducesAFirstCountAndTheRowFillsIn() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val db = StoreFactory.openInMemory(io)
        try {
            LocalStore(db).insertLiveSamples(
                listOf(QuantitySample(MetricKind.HEART_RATE, Instant.parse("2026-10-21T08:00:00Z"), value = 61.0)),
                now = Instant.parse("2026-10-21T08:00:01Z"),
            )
            val source = StorageSource({ db }, fileBytes = { 4_096L }, io = io)
            val vm = RingViewModel(null, "Ring", backgroundScope, details = DetailsSources(storage = source.outcomes()), clockTicks = flowOf(Unit))
            runCurrent()
            fun value() = vm.uiState.value.details.rows.single { it.label == "Storage" }.value
            assertEquals("not available", value())

            vm.onAction(RingAction.DetailsShown(true))
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()

            assertTrue(value().startsWith("4 KB on disk"), value())
        } finally {
            db.close()
        }
    }

    @Test
    fun aFailingStoreShowsItsReasonInTheRowOnceTheCardIsOpen() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val db = StoreFactory.openInMemory(io)
        db.close()
        val source = StorageSource({ db }, fileBytes = { 1L }, io = io)
        val vm = RingViewModel(null, "Ring", backgroundScope, details = DetailsSources(storage = source.outcomes()), clockTicks = flowOf(Unit))
        runCurrent()
        vm.onAction(RingAction.DetailsShown(true))
        advanceTimeBy(5_000)
        runCurrent()

        val value = vm.uiState.value.details.rows.single { it.label == "Storage" }.value
        assertTrue(value.startsWith("couldn't count the store ("), value)
    }
}
