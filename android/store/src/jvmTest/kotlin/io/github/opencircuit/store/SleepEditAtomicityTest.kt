package io.github.opencircuit.store

import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The night edit and its queued Health write are one unit: a failure between the row write and the
 * queue write — injected at the store's own seam — leaves the row, the undo stack, the onset AND the
 * queue exactly as they were, read back, and the call throws rather than half-saving. A queue this
 * build cannot read stops the edit too, so an edit is never stored without its Health write queued.
 */
class SleepEditAtomicityTest {

    private val ref = Instant.ofEpochSecond(1_750_000_000)
    private val zone = ZoneOffset.UTC
    private val seededAt = Instant.parse("2025-06-16T09:00:00Z")
    private val firstEditAt = Instant.parse("2025-06-16T10:00:00Z")
    private val now = Instant.parse("2025-06-16T11:00:00Z")

    private fun at(hours: Double): Instant = ref.plusMillis((hours * 3_600_000).toLong())

    private class Injected : RuntimeException("injected failure between the row write and the queue write")

    private val recordedTimeline = listOf(
        SleepSegment(at(0.0), at(0.5), SleepStage.AWAKE),
        SleepSegment(at(0.5), at(7.75), SleepStage.ASLEEP_CORE),
        SleepSegment(at(7.75), at(8.0), SleepStage.AWAKE),
    )

    private fun timeline(start: Double, end: Double) = listOf(
        SleepSegment(at(start), at(start + 0.25), SleepStage.AWAKE),
        SleepSegment(at(start + 0.25), at(end), SleepStage.ASLEEP_CORE),
    )

    private suspend fun seedEditedNight(store: SleepStore) {
        store.saveSleepSummary(
            SleepStaging.summary(recordedTimeline),
            night = at(0.0), inBedStart = at(0.0), inBedEnd = at(8.0), sleepOnset = at(0.5), sleepWake = at(7.75),
            extras = SleepNightExtras(hypnogram = recordedTimeline), now = seededAt, zone = zone,
        )
        // A first edit, so the undo stack, the onset and the queue all hold something to keep.
        val first = timeline(-1.0, 9.0)
        assertEquals(
            SleepEditSaveOutcome.SAVED,
            store.applySleepEditQueuingHealth(at(0.0), SleepEdit.Times(at(-1.0), at(-0.75), at(9.0)), SleepStaging.summary(first), first, firstEditAt, zone),
        )
    }

    private data class Snapshot(val night: StoredNight?, val priorTimes: String?, val onset: String?, val queue: List<PendingSleepReconcile>)

    private suspend fun snapshot(db: StoreDatabase, store: SleepStore): Snapshot {
        val night = store.sleepSummary(at(0.0), zone)
        val key = assertNotNull(night).night
        return Snapshot(
            night,
            db.kvDao().get(NightOverlays.key(NightOverlays.PRIOR_TIMES, key))?.value,
            db.kvDao().get(NightOverlays.key(NightOverlays.ONSET, key))?.value,
            store.pendingSleepReconciles(),
        )
    }

    @Test
    fun aFailureBetweenTheRowWriteAndTheQueueWriteLeavesEverythingAsItWas() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seedEditedNight(store)
            val before = snapshot(db, store)
            val second = timeline(-0.5, 8.5)

            assertFailsWith<Injected> {
                store.applySleepEditQueuingHealth(
                    at(0.0), SleepEdit.Times(at(-0.5), at(-0.25), at(8.5)), SleepStaging.summary(second), second, now, zone,
                    beforeQueue = { throw Injected() },
                )
            }

            assertEquals(before, snapshot(db, store), "row, undo stack, onset and queue are exactly as before")
        }
    }

    @Test
    fun theSeamRunsAfterTheRowIsWrittenInsideTheSameTransaction() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seedEditedNight(store)
            val second = timeline(-0.5, 8.5)
            var seenWake: Instant? = null

            store.applySleepEditQueuingHealth(
                at(0.0), SleepEdit.Times(at(-0.5), at(-0.25), at(8.5)), SleepStaging.summary(second), second, now, zone,
                beforeQueue = { seenWake = store.sleepSummary(at(0.0), zone)?.currentWake },
            )

            assertEquals(at(8.5), seenWake, "the failure point really sits between the two writes")
        }
    }

    @Test
    fun aQueueThisBuildCannotReadStopsTheEditAndIsNotWrittenOver() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seedEditedNight(store)
            db.kvDao().upsert(StoreKvEntity(PendingSleepReconciles.KEY, "not a queue", now.toStoredMillis()))
            val night = store.sleepSummary(at(0.0), zone)
            val second = timeline(-0.5, 8.5)

            assertFailsWith<SleepStoreException.UnreadablePendingReconcile> {
                store.applySleepEditQueuingHealth(at(0.0), SleepEdit.Times(at(-0.5), at(-0.25), at(8.5)), SleepStaging.summary(second), second, now, zone)
            }

            assertEquals(night, store.sleepSummary(at(0.0), zone), "the edit was not stored")
            assertEquals("not a queue", db.kvDao().get(PendingSleepReconciles.KEY)?.value, "the unreadable queue is kept as stored")
            assertTrue(assertNotNull(night).isManuallyEdited)
        }
    }
}
