package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.details.SaveEvent
import io.github.opencircuit.app.details.SaveKind
import io.github.opencircuit.ringkit.BulkRecord
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.NightStager
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.TemperatureSample
import io.github.opencircuit.store.BlobStore
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.SleepEditSaveOutcome
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** What saving a night edit came to. */
sealed interface NightSave {
    /** Stored and queued for Health Connect; [queuedForHealth] when the switch is off so the write waits. */
    data class Saved(val queuedForHealth: Boolean, val base: SleepEditSource.Base) : NightSave

    /** The times are the night's current ones to the picker minute: nothing was stored. */
    data object Unchanged : NightSave

    /** The times fail the rules (the archive or the night moved since the sheet opened). */
    data class Rejected(val reason: SleepEdit.Invalid) : NightSave

    /** The recompute produced no timeline: nothing was stored. */
    data object NothingStaged : NightSave

    /** No night is stored for that day any more. */
    data object NoNight : NightSave

    /** The store failed; [kind] is the failure's class name, never a message. Nothing was stored. */
    data class Failed(val kind: String) : NightSave
}

/** What saving a nap came to. */
sealed interface NapSave {
    /** Stored; [queuedForHealth] when the switch is off so the write waits. */
    data class Saved(val queuedForHealth: Boolean) : NapSave

    /** The store refused it: the window shares time with a stored night, a nap is already there, or none is stored to edit. */
    data object Refused : NapSave

    /** The store failed; [kind] is the failure's class name. Nothing was stored. */
    data class Failed(val kind: String) : NapSave
}

/** The Sleep tab's writes: a night edit, a nap, the rating. Each is one store write plus the Health write it asks for. */
interface SleepEditing {
    /** The sheet an edit of the night keyed [night] is offered, or null when no night is stored for it. */
    suspend fun openNight(night: Instant, zone: ZoneId): SleepEditSource.Sheet?

    /** Saves [times] as the edit of [night], from the [opened] sheet and the archive as it is now. */
    suspend fun saveNight(night: Instant, times: SleepEdit.Times, opened: SleepEditSource.Sheet, zone: ZoneId): NightSave

    /** Adds the wearer's nap `[start, end]`. */
    suspend fun addNap(start: Instant, end: Instant, zone: ZoneId): NapSave

    /** Edits the nap detected at [originalStart] to `[start, end]`. */
    suspend fun editNap(originalStart: Instant, start: Instant, end: Instant, zone: ZoneId): NapSave

    /** Stores the 1-9 rating of the night keyed [night]; false when no night is stored for it. */
    suspend fun rate(night: Instant, score: Int, zone: ZoneId): Boolean
}

/**
 * The Sleep tab's writes over the app's one database. Every save is one store write, then — only
 * when it stored something — one [requestHealthWrite] (which is a no-op while the Send to Health
 * Connect switch is off) and one [record]ed line. Health Connect is never reached from here except
 * through [requestHealthWrite].
 */
class SleepEditor(
    private val database: suspend () -> StoreDatabase,
    private val ringIds: () -> List<String>,
    private val wallClock: () -> Instant,
    private val requestHealthWrite: () -> Unit,
    private val healthOn: () -> Boolean,
    private val record: (SaveEvent) -> Unit,
    private val io: CoroutineDispatcher,
) : SleepEditing {

    override suspend fun openNight(night: Instant, zone: ZoneId): SleepEditSource.Sheet? = withContext(io) {
        val db = database()
        val stored = SleepStore(db).sleepSummary(night, zone) ?: return@withContext null
        SleepEditSource.open(SleepEditSource.Night.of(stored), archive(db))
    }

    override suspend fun saveNight(night: Instant, times: SleepEdit.Times, opened: SleepEditSource.Sheet, zone: ZoneId): NightSave = withContext(io) {
        try {
            val db = database()
            val store = SleepStore(db)
            val stored = store.sleepSummary(night, zone) ?: return@withContext NightSave.NoNight
            val shown = SleepEditSource.Night.of(stored)
            val from = opened.bounds.earliest.minus(TEMPERATURE_MARGIN)
            val to = opened.bounds.latest.plus(TEMPERATURE_MARGIN)
            val temperatures = LocalStore(db).samples(MetricKind.TEMPERATURE, from, to).map { TemperatureSample(it.start, it.value) }
            val recent = store.recentSleepSummaries(RECENT_NIGHTS).map { NightStager.RecentNight(it.night, it.hrDeep, it.skinTempC) }
            when (val outcome = SleepEditSource.save(shown, times, opened, archive(db), zone, temperatures, recent)) {
                is SleepEditSource.Outcome.Rejected -> NightSave.Rejected(outcome.reason)
                SleepEditSource.Outcome.Unchanged -> NightSave.Unchanged
                SleepEditSource.Outcome.NothingStaged -> NightSave.NothingStaged
                is SleepEditSource.Outcome.Edit -> {
                    val at = wallClock()
                    when (store.applySleepEditQueuingHealth(night, outcome.times, outcome.summary, outcome.segments, at, zone)) {
                        SleepEditSaveOutcome.NO_NIGHT -> NightSave.NoNight
                        SleepEditSaveOutcome.UNCHANGED -> NightSave.Unchanged
                        SleepEditSaveOutcome.SAVED -> {
                            val queued = !healthOn()
                            requestHealthWrite()
                            record(SaveEvent(SaveKind.NIGHT_EDITED, at, queuedForHealth = queued))
                            NightSave.Saved(queued, outcome.base)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NightSave.Failed(e::class.java.simpleName)
        }
    }

    override suspend fun addNap(start: Instant, end: Instant, zone: ZoneId): NapSave = withContext(io) {
        napSave(SaveKind.NAP_ADDED) { store, at -> store.addManualNap(start, end, at, zone) }
    }

    override suspend fun editNap(originalStart: Instant, start: Instant, end: Instant, zone: ZoneId): NapSave = withContext(io) {
        napSave(SaveKind.NAP_EDITED) { store, at -> store.editNap(originalStart, start, end, at, zone) }
    }

    private suspend fun napSave(kind: SaveKind, write: suspend (SleepStore, Instant) -> Boolean): NapSave = try {
        val at = wallClock()
        if (!write(SleepStore(database()), at)) {
            NapSave.Refused
        } else {
            val queued = !healthOn()
            requestHealthWrite()
            record(SaveEvent(kind, at, queuedForHealth = queued))
            NapSave.Saved(queued)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        NapSave.Failed(e::class.java.simpleName)
    }

    override suspend fun rate(night: Instant, score: Int, zone: ZoneId): Boolean = withContext(io) {
        val store = SleepStore(database())
        if (store.sleepSummary(night, zone) == null) return@withContext false
        val at = wallClock()
        store.setFeelScore(score, night, at, zone)
        record(SaveEvent(SaveKind.RATED, at))
        true
    }

    /** The epoch records of every remembered ring: what a re-stage reads, as it is now. */
    private suspend fun archive(db: StoreDatabase): List<BulkRecord> = ringIds().flatMap { BlobStore(db).loadEpochArchive(it).records }

    private companion object {
        /** Stored nights the personal baseline reads (the sync's own count). */
        const val RECENT_NIGHTS = 40

        /** Skin temperatures are read this far either side of what the sheet offers. */
        val TEMPERATURE_MARGIN: Duration = Duration.ofHours(1)
    }
}
