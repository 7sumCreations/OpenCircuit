package io.github.opencircuit.app

import io.github.opencircuit.app.details.DetailsSources
import io.github.opencircuit.app.details.StorageOutcome
import io.github.opencircuit.app.ring.RingViewModel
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Tapping Copy again while a copy is still counting the store starts nothing new; once it is done, Copy works again. */
class CopyOverlapTest {

    private fun TestScope.vm(storage: Flow<StorageOutcome>) =
        RingViewModel(null, "Ring", backgroundScope, details = DetailsSources(storage = storage), clockTicks = flowOf(Unit))

    @Test
    fun aTapWhileACopyIsPendingIsIgnoredAndALaterTapCopiesAgain() = runTest {
        val vm = vm(flow { awaitCancellation() })
        runCurrent()

        val first = async { vm.copyDetailsText() }
        runCurrent()
        val second = async { vm.copyDetailsText() }
        runCurrent()
        assertNull(second.await(), "the second tap found a copy pending")

        advanceTimeBy(3_500)
        runCurrent()
        assertNotNull(first.await(), "the first copy finished with its text")

        val third = async { vm.copyDetailsText() }
        advanceTimeBy(3_500)
        runCurrent()
        assertNotNull(third.await(), "Copy works again once the pending one is done")
    }
}
