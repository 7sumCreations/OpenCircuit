package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.today.TodayRepository
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/**
 * What the Sleep tab holds of the store for one load: the night shown, [day] the wake day it was
 * asked for (null: the newest night), and [newestNight] the key of the newest stored night whatever
 * the day — null only when no night is stored at all, so "nothing stored" and "nothing for that day"
 * are told apart.
 */
data class SleepStored(
    val night: SleepNightInput?,
    val newestNight: Instant?,
    val day: LocalDate? = null,
)

/** Where the Sleep tab's stored nights come from, and when they changed. */
interface SleepSource {
    /** Revision 0 at once, then a higher one after each settled burst of committed writes. */
    fun revisions(): Flow<Long>

    /**
     * The night keyed on [day] (its wake day) in [zone], or the newest stored night when [day] is
     * null, read off the main thread.
     */
    suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored
}

/**
 * The Sleep tab's reads over the app's one database: one indexed night row (or the newest), never
 * the whole history. Refreshing follows the store the way Today's does — the store's own change
 * announcements, turned into one revision per settled burst — so a write from any writer reaches it.
 */
class SleepRepository(
    private val database: suspend () -> StoreDatabase,
    private val io: CoroutineContext = Dispatchers.IO,
    private val settle: Duration = TodayRepository.SETTLE,
) : SleepSource {

    override fun revisions(): Flow<Long> = TodayRepository.revisions(TodayRepository.storeChanges(database), settle)

    override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = withContext(io) {
        val store = SleepStore(database())
        val newest = store.latestSleepSummary()
        val shown = if (day == null) {
            newest
        } else {
            val from = day.atStartOfDay(zone).toInstant()
            store.sleepSummaries(from, day.plusDays(1).atStartOfDay(zone).toInstant()).firstOrNull()
        }
        SleepStored(night = shown?.let(SleepNightInput::of), newestNight = newest?.night, day = day)
    }
}
