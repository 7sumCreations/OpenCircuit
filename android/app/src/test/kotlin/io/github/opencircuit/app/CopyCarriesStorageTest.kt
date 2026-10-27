package io.github.opencircuit.app

import io.github.opencircuit.app.details.DetailsSources
import io.github.opencircuit.app.details.StorageOutcome
import io.github.opencircuit.app.details.StorageReport
import io.github.opencircuit.app.ring.RingViewModel
import io.github.opencircuit.store.StoreFootprint
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Copy button is drawn on the collapsed card too, where the store is not counted. The pasted
 * text must still carry a real Storage row: Copy asks for a count first, waits briefly for it, and
 * says "counting…" (never "not available") if none arrives in time.
 */
class CopyCarriesStorageTest {

    private val footprint = StoreFootprint(rowsPerTable = mapOf("stored_sample" to 3L), samplesPerKind = emptyMap(), firstSample = null, lastSample = null)

    private fun TestScope.vm(storage: Flow<StorageOutcome>) =
        RingViewModel(null, "Ring", backgroundScope, details = DetailsSources(storage = storage), clockTicks = flowOf(Unit))

    private fun storageLine(copy: String) = copy.lines().single { it.startsWith("Storage:") }

    @Test
    fun aCardThatWasNeverOpenedStillCopiesTheCountedStore() = runTest {
        val vm = vm(flowOf(StorageOutcome.Counted(StorageReport(4_096L, footprint))))
        runCurrent()
        assertEquals("Storage: not available", storageLine(vm.uiState.value.details.copyText))

        val copy = async { vm.copyTextWithStorage() }
        runCurrent()
        val line = storageLine(copy.await())

        assertTrue(line.startsWith("Storage: 4 KB on disk"), line)
    }

    @Test
    fun aStoreThatNeverAnswersCopiesCountingAfterTheWait() = runTest {
        val vm = vm(flow { awaitCancellation() })
        runCurrent()

        val copy = async { vm.copyTextWithStorage() }
        advanceTimeBy(3_500)
        runCurrent()

        assertEquals("Storage: counting…", storageLine(copy.await()))
    }

    @Test
    fun aFailedCountCopiesItsKind() = runTest {
        val vm = vm(flowOf(StorageOutcome.Failed("IllegalStateException")))
        runCurrent()

        val copy = async { vm.copyTextWithStorage() }
        runCurrent()
        val line = storageLine(copy.await())

        assertEquals("Storage: couldn't count the store (IllegalStateException)", line)
        assertFalse("not available" in line)
    }
}
