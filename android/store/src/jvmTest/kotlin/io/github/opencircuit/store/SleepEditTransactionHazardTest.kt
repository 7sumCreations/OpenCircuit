package io.github.opencircuit.store

import androidx.room3.withWriteTransaction
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The premise of saving a night edit and queuing its Health write as one unit: one outer write
 * transaction can hold the edit's own writes (the edited row, its undo stack and its onset) AND the
 * reconcile-queue upsert, and a failure injected between the two, or after both, leaves the stored
 * night and the queue exactly as they were. The edit method is called inside the outer transaction,
 * so this also proves a write transaction opened inside another joins it rather than committing on
 * its own. Without that, a crash between "edit saved" and "queued" would lose the edit from Health
 * Connect for good.
 */
class SleepEditTransactionHazardTest {

    private val ref = Instant.ofEpochSecond(1_750_000_000)
    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2025-06-16T09:00:00Z")

    private fun at(hours: Double): Instant = ref.plusMillis((hours * 3_600_000).toLong())

    private class Injected : RuntimeException("injected failure between the two writes")

    private suspend fun seed(store: SleepStore) {
        store.saveSleepSummary(
            SleepStaging.Summary(
                inBed = Duration.ofHours(8), awake = Duration.ofMinutes(30), light = Duration.ofHours(5),
                deep = Duration.ofMinutes(90), rem = Duration.ofMinutes(60),
            ),
            night = at(0.0), inBedStart = at(0.0), inBedEnd = at(8.0), sleepOnset = at(0.5), sleepWake = at(7.75), now = now, zone = zone,
        )
    }

    private val edited = SleepEdit.Window(inBedStart = at(-1.0), inBedEnd = at(9.0))
    private val editedSegments = listOf(
        SleepSegment(at(-1.0), at(9.0), SleepStage.IN_BED),
        SleepSegment(at(-1.0), at(9.0), SleepStage.ASLEEP_CORE),
    )
    private val queued = PendingSleepReconcile(
        night = at(0.0), inBedStart = at(-1.0), sleepOnset = at(-1.0), sleepWake = at(9.0), segments = editedSegments,
    )

    private suspend fun editInsideTransaction(db: StoreDatabase, store: SleepStore, failAfterEdit: Boolean, failAfterQueue: Boolean) {
        db.withWriteTransaction {
            assertTrue(
                store.applySleepEdit(
                    at(0.0), editedWindow = edited, summary = SleepStaging.summary(editedSegments),
                    sleepOnset = at(-1.0), sleepWake = at(9.0), now = now, zone = zone,
                ),
            )
            if (failAfterEdit) throw Injected()
            PendingSleepReconciles(db.kvDao()).upsert(queued, zone, now)
            if (failAfterQueue) throw Injected()
        }
    }

    @Test
    fun theEditAndTheQueuedWriteCommitTogether() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            editInsideTransaction(db, store, failAfterEdit = false, failAfterQueue = false)

            val row = assertNotNull(store.sleepSummary(at(0.0), zone))
            assertTrue(row.isManuallyEdited, "the edit is stored")
            assertEquals(listOf(queued), store.pendingSleepReconciles(), "and its Health write is queued")
        }
    }

    @Test
    fun aFailureBetweenTheEditAndTheQueueLeavesBothAsTheyWere() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            assertFailsWith<Injected> { editInsideTransaction(db, store, failAfterEdit = true, failAfterQueue = false) }

            val row = assertNotNull(store.sleepSummary(at(0.0), zone))
            assertFalse(row.isManuallyEdited, "the half-done edit was rolled back")
            assertEquals(at(8.0), row.currentInBedEnd, "the shown window is still the recorded one")
            assertEquals(emptyList(), store.pendingSleepReconciles(), "nothing was queued")
        }
    }

    @Test
    fun aFailureAfterBothWritesRollsBackBoth() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            assertFailsWith<Injected> { editInsideTransaction(db, store, failAfterEdit = false, failAfterQueue = true) }

            assertFalse(assertNotNull(store.sleepSummary(at(0.0), zone)).isManuallyEdited, "the edit was rolled back")
            assertEquals(emptyList(), store.pendingSleepReconciles(), "and so was the queue")
        }
    }
}
