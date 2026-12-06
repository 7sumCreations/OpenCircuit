package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The Sleep tab reloads because the store changed, not on a timer. Through the real store: a night
 * saved by another writer (a second handle on the database, as the sync's own writer is) is
 * announced after the store has been quiet, and the reload that follows reads it; a burst of saves
 * is one reload, not one per save; by day or as the newest night, an unknown day reads as nothing
 * for that day while the newest stored night is still known.
 */
class SleepRepositoryRevisionTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-10T09:00:00Z")

    private suspend fun save(db: StoreDatabase, dayStart: Instant) {
        val bed = dayStart.minusSeconds(4_000)
        val wake = dayStart.plusSeconds(22_000)
        val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
        SleepStore(db).saveSleepSummary(
            SleepStaging.summary(timeline), dayStart, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600),
            SleepNightExtras(sleepScore = 70, hypnogram = timeline), now, utc,
        )
    }

    private fun day(d: String): Instant = LocalDate.parse(d).atStartOfDay(utc).toInstant()

    @Test
    fun aNightAnotherWriterSavesIsAnnouncedAndTheReloadReadsIt() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val repository = SleepRepository({ db })
            val revisions = Channel<Long>(Channel.UNLIMITED)
            coroutineScope {
                val watcher = launch { repository.revisions().collect { revisions.send(it) } }
                assertEquals(0L, withTimeoutOrNull(5_000) { revisions.receive() })
                val before = repository.load(null, utc)
                assertNull(before.night, "nothing stored yet")
                assertNull(before.newestNight)

                async(Dispatchers.IO) { save(db, day("2026-12-06")) }.await()

                assertEquals(1L, withTimeoutOrNull(5_000) { revisions.receive() }, "the committed night was not announced")
                val after = repository.load(null, utc)
                assertNotNull(after.night)
                assertEquals(day("2026-12-06"), after.night!!.night)
                watcher.cancel()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun aBurstOfSavesInsideTheQuietPeriodIsOneReloadNotOnePerSave() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            val repository = SleepRepository({ db })
            val seen = Channel<Long>(Channel.UNLIMITED)
            coroutineScope {
                val watcher = launch { repository.revisions().collect { seen.send(it) } }
                assertEquals(0L, withTimeoutOrNull(5_000) { seen.receive() })
                async(Dispatchers.IO) {
                    listOf("2026-12-04", "2026-12-05", "2026-12-06").forEach { save(db, day(it)) }
                }.await()
                assertEquals(1L, withTimeoutOrNull(5_000) { seen.receive() })
                // The quiet period is 300 ms: wait well past it for any second revision the burst should not make.
                delay(1_000)
                assertNull(seen.tryReceive().getOrNull(), "three saves in a burst were announced more than once")
                watcher.cancel()
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun aDayWithNoNightReadsAsNothingForThatDayWhileTheNewestNightIsStillKnown() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            save(db, day("2026-12-06"))
            val repository = SleepRepository({ db })
            val missing = repository.load(LocalDate.parse("2026-12-03"), utc)
            assertNull(missing.night)
            assertEquals(day("2026-12-06"), missing.newestNight)
            assertEquals(LocalDate.parse("2026-12-03"), missing.day)
            val there = repository.load(LocalDate.parse("2026-12-06"), utc)
            assertEquals(day("2026-12-06"), assertNotNull(there.night).night)
        } finally {
            db.close()
        }
    }

    @Test
    fun theNightIsMappedToTheValuesItShowsThroughTheRealStoreRow() = runBlocking<Unit> {
        val db = StoreFactory.openInMemory()
        try {
            save(db, day("2026-12-06"))
            val night = assertNotNull(SleepRepository({ db }).load(null, utc).night)
            assertEquals(70, night.sleepScore)
            assertEquals(false, night.isEdited)
            assertEquals(2, night.hypnogram.size)
            assertEquals(day("2026-12-06").minusSeconds(4_000), night.inBedStart)
        } finally {
            db.close()
        }
    }
}
