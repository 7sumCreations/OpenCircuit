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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Saving a wearer's night edit through the one store method that also queues the night's Health
 * write: a saved edit leaves the edited row, its undo stack, its onset AND one queue item for that
 * day, all read back from the store; an unchanged save (the same picker minutes) writes nothing and
 * queues nothing; a re-edit replaces the day's queue item; a day with no night queues nothing.
 */
class SleepEditQueuesReconcileTest {

    private val ref = Instant.ofEpochSecond(1_750_000_000)
    private val zone = ZoneOffset.UTC
    private val seededAt = Instant.parse("2025-06-16T09:00:00Z")
    private val now = Instant.parse("2025-06-16T10:00:00Z")

    private fun at(hours: Double): Instant = ref.plusMillis((hours * 3_600_000).toLong())

    private val recordedTimeline = listOf(
        SleepSegment(at(0.0), at(0.5), SleepStage.AWAKE),
        SleepSegment(at(0.5), at(4.0), SleepStage.ASLEEP_CORE),
        SleepSegment(at(4.0), at(5.5), SleepStage.ASLEEP_DEEP),
        SleepSegment(at(5.5), at(7.75), SleepStage.ASLEEP_REM),
        SleepSegment(at(7.75), at(8.0), SleepStage.AWAKE),
    )

    private suspend fun seed(store: SleepStore) {
        store.saveSleepSummary(
            SleepStaging.summary(recordedTimeline),
            night = at(0.0), inBedStart = at(0.0), inBedEnd = at(8.0), sleepOnset = at(0.5), sleepWake = at(7.75),
            extras = SleepNightExtras(hypnogram = recordedTimeline), now = seededAt, zone = zone,
        )
    }

    private fun editedTimeline(start: Double, end: Double) = listOf(
        SleepSegment(at(start), at(start + 0.25), SleepStage.AWAKE),
        SleepSegment(at(start + 0.25), at(end), SleepStage.ASLEEP_CORE),
    )

    private suspend fun save(store: SleepStore, start: Double, onset: Double, end: Double, timeline: List<SleepSegment>?) =
        store.applySleepEditQueuingHealth(
            night = at(0.0),
            times = SleepEdit.Times(at(start), at(onset), at(end)),
            summary = SleepStaging.summary(timeline ?: editedTimeline(start, end)),
            hypnogram = timeline,
            now = now,
            zone = zone,
        )

    @Test
    fun aSavedEditIsStoredWithItsUndoStackOnsetAndOneQueuedHealthWrite() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            val timeline = editedTimeline(-1.0, 9.0)

            assertEquals(SleepEditSaveOutcome.SAVED, save(store, -1.0, -0.75, 9.0, timeline))

            val row = assertNotNull(store.sleepSummary(at(0.0), zone))
            assertTrue(row.isManuallyEdited, "the edit is stored")
            assertEquals(at(-1.0), row.currentInBedStart)
            assertEquals(at(-0.75), row.currentOnset, "the edited onset is kept")
            assertEquals(at(9.0), row.currentWake)
            assertEquals(timeline, row.hypnogram, "the edited timeline is stored")
            assertEquals(recordedTimeline, row.recordedHypnogram, "the ring's reading is kept beside it")
            assertNotNull(db.kvDao().get(NightOverlays.key(NightOverlays.PRIOR_TIMES, row.night)), "the undo stack holds the replaced times")
            assertEquals(
                listOf(PendingSleepReconcile(row.night, at(-1.0), at(-0.75), at(9.0), timeline)),
                store.pendingSleepReconciles(),
                "the night's Health write is queued with the edit's times and timeline",
            )
        }
    }

    @Test
    fun anUnchangedSaveWritesNothingAndQueuesNothing() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            val before = assertNotNull(store.sleepSummary(at(0.0), zone))
            // The same picker minutes as stored, seconds apart (every seeded time sits 40 s into its minute).
            val outcome = store.applySleepEditQueuingHealth(
                night = at(0.0),
                times = SleepEdit.Times(at(0.0).plusSeconds(15), at(0.5).plusSeconds(10), at(7.75).minusSeconds(30)),
                summary = SleepStaging.summary(editedTimeline(0.0, 7.75)),
                hypnogram = editedTimeline(0.0, 7.75),
                now = now,
                zone = zone,
            )

            assertEquals(SleepEditSaveOutcome.UNCHANGED, outcome)
            assertEquals(before, store.sleepSummary(at(0.0), zone), "the row is untouched")
            assertNull(db.kvDao().get(NightOverlays.key(NightOverlays.PRIOR_TIMES, before.night)), "no undo entry")
            assertNull(db.kvDao().get(NightOverlays.key(NightOverlays.ONSET, before.night)), "no onset")
            assertEquals(emptyList(), store.pendingSleepReconciles(), "nothing is queued")
        }
    }

    @Test
    fun anUnchangedReSaveOfAnEditedNightKeepsTheQueuedItemAsItWas() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            save(store, -1.0, -0.75, 9.0, editedTimeline(-1.0, 9.0))
            val queued = store.pendingSleepReconciles()

            assertEquals(SleepEditSaveOutcome.UNCHANGED, save(store, -1.0, -0.75, 9.0, editedTimeline(-1.0, 8.5)))
            assertEquals(queued, store.pendingSleepReconciles(), "the same minutes queue nothing new")
        }
    }

    @Test
    fun aReEditReplacesTheDaysQueuedItem() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)
            save(store, -1.0, -0.75, 9.0, editedTimeline(-1.0, 9.0))
            val second = editedTimeline(-0.5, 8.5)

            assertEquals(SleepEditSaveOutcome.SAVED, save(store, -0.5, -0.25, 8.5, second))

            val night = assertNotNull(store.sleepSummary(at(0.0), zone)).night
            assertEquals(
                listOf(PendingSleepReconcile(night, at(-0.5), at(-0.25), at(8.5), second)),
                store.pendingSleepReconciles(),
                "one item per day, the latest edit's",
            )
        }
    }

    @Test
    fun anEditWithoutANewTimelineQueuesTheStoredTimeline() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)
            seed(store)

            assertEquals(SleepEditSaveOutcome.SAVED, save(store, 0.0, 0.5, 7.5, timeline = null))

            val row = assertNotNull(store.sleepSummary(at(0.0), zone))
            assertEquals(recordedTimeline, row.hypnogram, "the stored timeline is left alone")
            assertEquals(listOf(PendingSleepReconcile(row.night, at(0.0), at(0.5), at(7.5), recordedTimeline)), store.pendingSleepReconciles())
        }
    }

    @Test
    fun aDayWithNoStoredNightQueuesNothing() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = SleepStore(db)

            assertEquals(SleepEditSaveOutcome.NO_NIGHT, save(store, -1.0, -0.75, 9.0, editedTimeline(-1.0, 9.0)))
            assertEquals(emptyList(), store.pendingSleepReconciles())
            assertNull(store.latestSleepSummary(), "no night appears")
        }
    }
}
