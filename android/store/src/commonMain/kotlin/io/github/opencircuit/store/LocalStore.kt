package io.github.opencircuit.store

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import io.github.opencircuit.ringkit.Command
import io.github.opencircuit.ringkit.CumulativeMetricAccumulator
import io.github.opencircuit.ringkit.CumulativeMetricState
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.HRSample
import io.github.opencircuit.ringkit.LiveHR
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.StepWindow
import io.github.opencircuit.ringkit.SyncCursor
import io.github.opencircuit.ringkit.isCumulativeCounter
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// The store's ingest path: ring samples and the per-metric sync cursor, committed together.
// Port of upstream ios/OpenCircuit/Store/LocalStore.swift (@ b1c2fdd): `IngestPreview` (:878),
// `storeCursorRows` (:891), `previewIngest` (:899), `loadCursor` (:929), `ingest` (:941-1028),
// `isPlausible` (:1039), `samples` (:1177), `latestSample(kind:)` (:1192), `upsertCursor` (:3126)
// and `cumulativeState` (:3136); the other sample reads (`latestSample(kind:before:)` :813,
// `earliestSample` :831 / :842, `recentSamples` :1184); daily steps and step samples
// (`addDailySteps` :3058, `todaySteps` :3073, `stepSamples` :3100, `latestDaily` :3105,
// `recentDailies` :3114, `dailies` :3119); daytime temperatures (:1073, :1079); the repairs
// (`purgeImplausibleHeartRate` :1090, `purgeImplausibleTimestamps` :1110,
// `repairFutureSyncCursors` :1144), with the purges'
// one-time latches from ios/OpenCircuit/App.swift (:624, :638); the period log
// (ios/OpenCircuit/CycleStore.swift :73-156), the headache log and the frozen headache-risk rows
// (ios/OpenCircuit/Store/HeadacheStore.swift :195-315, :332-406), without their health-write calls
// (`periodEntriesNeedingHealthMirror`, `recordPeriodEntryHK`, `pendingHeadacheEntries`,
// `recordHeadacheEntryHK`), which belong to the health-store port; and the Health Connect
// watermark (`healthMirroredKinds`, `pendingHealthSamples` :1215-1233, `markHealthWritten`,
// `loadHealthCursor` :1358-1377) and the sleep mark (`pendingHealthSleep`, `markSleepWritten`,
// `forceSleepCursorAtLeast` :1239-1279).
//
// Differences, each deliberate:
// - `now` and `zone` are parameters. Upstream reads the wall clock and `Calendar.current`; the
//   result is the same for the same clock and zone.
// - Every sample's times are cut to whole milliseconds before the cursor sees them, because that
//   is what the store keeps; otherwise a sub-millisecond sample would look newer than its own
//   stored cursor and be stored again on every re-sync.
// - A heart rate that is NaN or infinite is dropped as implausible; upstream's `Int(value)` traps.
//   A NaN or infinite value of any other kind is dropped too (a NaN cannot be stored here).
// - Step totals are `Long` (Swift's `Int` is 64-bit) and an overflowing total fails the write, as
//   Swift's `+=` traps; a failed day lookup fails the write (upstream's `try?` inserts a new row).
// - Nothing ages out: upstream deletes raw samples, step deltas and daytime readings older than 30
//   days (`sampleRetentionDays` :1051, `pruneExpiredSamples` :1058-1070); this store keeps every
//   reading for good (recorded in PORTING.md).
// - The two one-time purges keep their latch in this database and write it in the purge's own
//   transaction; upstream sets a UserDefaults flag after the purge has saved.
// - The period and headache logs share one implementation of upstream's save rules
//   (UserEntrySaveRules.kt), and a move whose original has vanished keeps the row already at the
//   destination (upstream deletes it). A failed fetch fails the write (upstream's `try?` treats it
//   as "no row").

/**
 * The on-device store over one [StoreDatabase]. Every write is one transaction: it commits whole
 * or not at all.
 */
class LocalStore internal constructor(
    private val db: StoreDatabase,
    private val sampleDao: SampleDao = db.sampleDao(),
    private val dailyDao: DailyDao = db.dailyDao(),
    private val kvDao: KvDao = db.kvDao(),
    private val userEntryDao: UserEntryDao = db.userEntryDao(),
) {
    constructor(db: StoreDatabase) : this(db, db.sampleDao(), db.dailyDao(), db.kvDao(), db.userEntryDao())

    private val periodTable = PeriodEntryTable(userEntryDao)

    private val headacheTable = HeadacheEntryTable(userEntryDao)

    // Period log (ios/OpenCircuit/CycleStore.swift :73-156). Every instant is cut to the stored
    // millisecond first, so comparisons and lookups see what the store keeps.

    /**
     * Saves the period starting at [start], in one transaction. With [originalStart] (an edit that
     * moved the start), the original entry moves to [start] and takes over the Health sample ids of
     * any entry already there. A change of flow, end or symptoms marks the entry for re-writing to
     * the health store, keeping its written ids so the stale samples can be deleted; a notes-only
     * edit does not.
     */
    suspend fun savePeriodEntry(
        start: Instant,
        end: Instant?,
        flowLevelRaw: Int,
        symptoms: List<String>,
        notes: String,
        now: Instant,
        originalStart: Instant? = null,
    ) {
        val key = start.toStoredMillis()
        val endMs = end?.toStoredMillis()
        val at = now.toStoredMillis()
        val tags = symptoms.toList()
        db.withWriteTransaction {
            periodTable.saveEntry(
                key = key,
                originalKey = originalStart?.toStoredMillis(),
                edited = { it.copy(end = endMs, flowLevelRaw = flowLevelRaw, symptoms = tags, notes = notes, updatedAt = at) },
                isClinicalChange = { it.flowLevelRaw != flowLevelRaw || it.end != endMs || it.symptoms != tags },
                fresh = {
                    StoredPeriodEntryEntity(start = key, end = endMs, flowLevelRaw = flowLevelRaw, symptoms = tags, notes = notes, updatedAt = at)
                },
            )
        }
    }

    /**
     * Deletes the period starting at [start] and returns the ids of the Health samples written for
     * it, for the caller to delete there; an empty list when there was no such entry.
     */
    suspend fun deletePeriodEntry(start: Instant): List<String> =
        db.withWriteTransaction {
            val row = userEntryDao.periodAt(start.toStoredMillis()) ?: return@withWriteTransaction emptyList()
            userEntryDao.deletePeriod(row)
            row.hkSampleUUIDs
        }

    /** Every logged period, oldest start first. */
    suspend fun allPeriodEntries(): List<PeriodEntry> = userEntryDao.allPeriods().map { it.toPeriodEntry() }

    /**
     * The logged periods the Health Connect writer has to look at, oldest start first (upstream
     * `periodEntriesNeedingHealthMirror`, CycleStore.swift:173-194): one never written or edited
     * since; one still open (a further day may have elapsed since its last write); or one whose
     * end day, in [zone], is after [today]'s (written up to today so far, its later days still to
     * come). Being here is not a decision to write: the writer decides, against the same clock.
     */
    suspend fun periodEntriesNeedingHealthMirror(today: Instant, zone: ZoneId): List<PeriodEntry> {
        val todayDay = startOfDay(today, zone)
        return userEntryDao.allPeriods().filter { row ->
            !row.healthWritten || row.end == null || startOfDay(row.end, zone) > todayDay
        }.map { it.toPeriodEntry() }
    }

    /**
     * Records what the Health Connect writer wrote for the period starting at [start] (upstream
     * `recordPeriodEntryHK`, CycleStore.swift:204-211): the record [ids] it names, and whether the
     * entry is now written up to date ([finalized]). Nothing happens when no period starts there.
     */
    suspend fun recordPeriodEntryHealthIds(start: Instant, ids: List<String>, finalized: Boolean) {
        val written = ids.toList()
        db.withWriteTransaction {
            val row = userEntryDao.periodAt(start.toStoredMillis()) ?: return@withWriteTransaction
            userEntryDao.updatePeriod(row.copy(hkSampleUUIDs = written, healthWritten = finalized))
        }
    }

    /**
     * As [recordPeriodEntryHealthIds], by a writer that wrote the entry with [writtenEnd] and
     * [writtenFlowLevelRaw]: it is finalized only if it still has them. An entry the wearer edited
     * while its records were sent keeps the ids named and stays to be written.
     */
    suspend fun recordPeriodEntryHealthIds(start: Instant, ids: List<String>, finalized: Boolean, writtenEnd: Instant?, writtenFlowLevelRaw: Int) {
        val written = ids.toList()
        db.withWriteTransaction {
            val row = userEntryDao.periodAt(start.toStoredMillis()) ?: return@withWriteTransaction
            val unchanged = row.end == writtenEnd?.toStoredMillis() && row.flowLevelRaw == writtenFlowLevelRaw
            userEntryDao.updatePeriod(row.copy(hkSampleUUIDs = written, healthWritten = finalized && unchanged))
        }
    }

    // Headache log (ios/OpenCircuit/Store/HeadacheStore.swift :195-315).

    /**
     * Saves the headache with [onset], in one transaction, under the period log's rules: a move
     * ([originalOnset]) relocates the original entry and takes over the ids of any entry at
     * [onset]; a change of severity, end or symptoms marks it for re-writing; notes, custom
     * symptoms and possible triggers do not. [source] and [importedHKUUID] are taken by a new entry
     * only; an edit keeps the entry's own.
     */
    suspend fun saveHeadacheEntry(
        onset: Instant,
        end: Instant?,
        severityRaw: Int,
        symptoms: List<String>,
        customSymptoms: List<String> = emptyList(),
        factors: List<String> = emptyList(),
        notes: String = "",
        source: HeadacheSource = HeadacheSource.USER,
        importedHKUUID: String? = null,
        originalOnset: Instant? = null,
        now: Instant,
    ) {
        val key = onset.toStoredMillis()
        val endMs = end?.toStoredMillis()
        val at = now.toStoredMillis()
        val tags = symptoms.toList()
        val custom = customSymptoms.toList()
        val triggers = factors.toList()
        db.withWriteTransaction {
            headacheTable.saveEntry(
                key = key,
                originalKey = originalOnset?.toStoredMillis(),
                edited = {
                    it.copy(
                        end = endMs, severityRaw = severityRaw, symptoms = tags, customSymptoms = custom,
                        factors = triggers, notes = notes, updatedAt = at,
                    )
                },
                isClinicalChange = { it.severityRaw != severityRaw || it.end != endMs || it.symptoms != tags },
                fresh = {
                    StoredHeadacheEntryEntity(
                        onset = key, end = endMs, severityRaw = severityRaw, symptoms = tags, customSymptoms = custom,
                        factors = triggers, notes = notes, sourceRaw = source.rawValue, importedHKUUID = importedHKUUID,
                        updatedAt = at,
                    )
                },
            )
        }
    }

    /**
     * Deletes the headache with [onset] and returns the ids of the Health samples written for it;
     * an empty list when there was no such entry.
     */
    suspend fun deleteHeadacheEntry(onset: Instant): List<String> =
        db.withWriteTransaction {
            val row = userEntryDao.headacheAt(onset.toStoredMillis()) ?: return@withWriteTransaction emptyList()
            userEntryDao.deleteHeadache(row)
            row.hkSampleUUIDs
        }

    /** Every logged headache, oldest onset first. */
    suspend fun allHeadacheEntries(): List<HeadacheEntry> = userEntryDao.allHeadaches().map { it.toHeadacheEntry() }

    /** Headaches with `from <= onset < to`, oldest first. */
    suspend fun headacheEntries(from: Instant, to: Instant): List<HeadacheEntry> =
        userEntryDao.headaches(from, to).map { it.toHeadacheEntry() }

    /** The health-store sample ids already imported as headaches, so a repeated import adds nothing. */
    suspend fun importedHeadacheHKUUIDs(): Set<String> = userEntryDao.importedHeadacheUUIDs().toSet()

    /**
     * The headaches not yet written to the health store, oldest onset first (upstream
     * `pendingHeadacheEntries`, HeadacheStore.swift:303-309): written cleared, and not imported from
     * the health store (writing one back would duplicate it). Bookkeeping only on Android: Health
     * Connect has no headache type, so nothing writes a headache and nothing marks one written.
     */
    suspend fun pendingHeadacheEntries(): List<HeadacheEntry> =
        userEntryDao.pendingHeadaches(HeadacheSource.HEALTH_IMPORT.rawValue).map { it.toHeadacheEntry() }

    // Frozen risk rows (ios/OpenCircuit/Store/HeadacheStore.swift :332-406).

    /**
     * Stores [row] unless its day is already scored, or its night is (a time-zone change moves the
     * day key; a night key never moves). Returns true when it was stored. A day's score is never
     * replaced: there is no update path, by design. One transaction. Throws
     * [IllegalArgumentException], writing nothing, when [HeadacheRiskDay.index] or
     * [HeadacheRiskDay.coverageFraction] is NaN or ±∞ (SQLite would bind NaN as NULL; ±∞ would be
     * frozen as the day's score for good).
     */
    suspend fun insertRiskDayIfAbsent(row: HeadacheRiskDay): Boolean {
        require(row.index.isFinite()) { "risk index ${row.index} is not a finite number" }
        require(row.coverageFraction.isFinite()) { "risk coverage ${row.coverageFraction} is not a finite number" }
        val stored = row.toEntity()
        return db.withWriteTransaction {
            if (userEntryDao.riskOn(stored.day) != null) return@withWriteTransaction false
            if (stored.nightKey != SleepEdit.DISTANT_PAST && userEntryDao.riskForNight(stored.nightKey) != null) {
                return@withWriteTransaction false
            }
            userEntryDao.insertRisk(stored)
            true
        }
    }

    /** The frozen row scoring the night [nightKey]; null for [SleepEdit.DISTANT_PAST] or none. */
    suspend fun riskRow(nightKey: Instant): HeadacheRiskDay? {
        val key = nightKey.toStoredMillis()
        if (key == SleepEdit.DISTANT_PAST) return null
        return userEntryDao.riskForNight(key)?.toRiskDay()
    }

    /** Frozen rows with `from <= day < to`, oldest first. */
    suspend fun riskDays(from: Instant, to: Instant): List<HeadacheRiskDay> = userEntryDao.riskDays(from, to).map { it.toRiskDay() }

    /**
     * Records, once, that [day]'s night was re-staged after its score was frozen ([sleepUpdatedAt]:
     * the summary's new update time). The score is untouched; a later call changes nothing, and
     * nothing happens when [day] has no row.
     */
    suspend fun markRiskRestaged(day: Instant, sleepUpdatedAt: Instant, now: Instant) {
        db.withWriteTransaction {
            val row = userEntryDao.riskOn(day.toStoredMillis()) ?: return@withWriteTransaction
            if (row.sleepRestaged) return@withWriteTransaction
            userEntryDao.updateRisk(
                row.copy(sleepRestaged = true, sleepUpdatedAt = sleepUpdatedAt.toStoredMillis(), updatedAt = now.toStoredMillis()),
            )
        }
    }

    /** Records that an alert fired for [day]; nothing happens when [day] has no row. */
    suspend fun markRiskAlerted(day: Instant, now: Instant) {
        db.withWriteTransaction {
            val row = userEntryDao.riskOn(day.toStoredMillis()) ?: return@withWriteTransaction
            userEntryDao.updateRisk(row.copy(alerted = true, updatedAt = now.toStoredMillis()))
        }
    }

    /** What [ingest] would do with a batch, without writing (upstream `IngestPreview`). */
    data class IngestPreview(
        val inputCount: Int = 0,
        val plausibleCount: Int = 0,
        val freshCount: Int = 0,
        val duplicateCount: Int = 0,
        val invalidTimestampCount: Int = 0,
        val invalidHeartRateCount: Int = 0,
        /** Samples of any kind whose value is NaN or infinite. */
        val invalidValueCount: Int = 0,
    )

    /**
     * Dry run of [ingest] for logging: how many samples are implausible, new or already stored.
     * Writes nothing.
     */
    suspend fun previewIngest(samples: List<QuantitySample>, now: Instant): IngestPreview {
        val cursor = cursorOf(storeCursorRows())
        var invalidTimestamp = 0
        var invalidHeartRate = 0
        var invalidValue = 0
        val plausible = ArrayList<QuantitySample>(samples.size)
        for (s in samples.map(::toStoredPrecision)) {
            when (plausibility(s, now)) {
                Plausibility.BAD_TIMESTAMP -> invalidTimestamp++
                Plausibility.BAD_HEART_RATE -> invalidHeartRate++
                Plausibility.BAD_VALUE -> invalidValue++
                Plausibility.PLAUSIBLE -> plausible += s
            }
        }
        val fresh = cursor.selectNewStaged(plausible).fresh.size
        return IngestPreview(
            inputCount = samples.size,
            plausibleCount = plausible.size,
            freshCount = fresh,
            duplicateCount = maxOf(plausible.size - fresh, 0),
            invalidTimestampCount = invalidTimestamp,
            invalidHeartRateCount = invalidHeartRate,
            invalidValueCount = invalidValue,
        )
    }

    /** The ingest cursor, rebuilt from the stored rows (health and export watermarks excluded). */
    suspend fun loadCursor(): SyncCursor = cursorOf(storeCursorRows())

    /**
     * Stores the plausible samples newer than the cursor and advances the cursor past them, in one
     * transaction: if anything fails, neither the samples nor the cursor move, and the same
     * samples are taken again on the next ingest.
     *
     * Cumulative counters (steps, active energy) are stored as per-epoch deltas with their raw
     * reading and the running day total; the day total restarts at local midnight in [zone].
     * Returns what was stored — for a cumulative counter, the delta sample.
     */
    suspend fun ingest(samples: List<QuantitySample>, now: Instant, zone: ZoneId): List<QuantitySample> =
        db.withWriteTransaction {
            val rows = storeCursorRows()
            val cursor = cursorOf(rows)

            // Plausibility before the cursor sees anything: a cursor only moves forward, so one
            // corrupt far-future sample would block every later real sample of its kind.
            val plausible = samples.map(::toStoredPrecision).filter { plausibility(it, now) == Plausibility.PLAUSIBLE }

            // Stage the advance; the cursor rows are written in this same transaction.
            val staged = cursor.selectNewStaged(plausible)
            if (staged.fresh.isEmpty()) return@withWriteTransaction emptyList()

            val toInsert = ArrayList<StoredSampleEntity>(staged.fresh.size)
            val ingested = ArrayList<QuantitySample>(staged.fresh.size)
            // One stored-state lookup per cumulative kind per batch; later samples of that kind in
            // the batch carry the state forward, restarting the day total at a new local day.
            val states = HashMap<MetricKind, CumulativeMetricState>()
            val stateDays = HashMap<MetricKind, Instant>()

            for (s in staged.fresh) {
                if (!s.kind.isCumulativeCounter) {
                    toInsert += StoredSampleEntity.of(s)
                    ingested += s
                    continue
                }
                val dayStart = startOfDay(s.start, zone)
                val existing = states[s.kind]
                val state = when {
                    existing == null -> cumulativeState(s.kind, before = s.start, zone = zone)
                    stateDays[s.kind] == dayStart -> existing
                    else -> CumulativeMetricState(previousRawValue = existing.previousRawValue, dailyTotal = 0.0)
                }
                val result = CumulativeMetricAccumulator.accumulate(s, state)
                val delta = s.copy(value = result.deltaValue)
                toInsert += StoredSampleEntity.of(delta, rawValue = result.rawValue, isDelta = true, dailyTotal = result.dailyTotal)
                states[s.kind] = CumulativeMetricState(previousRawValue = result.rawValue, dailyTotal = result.dailyTotal)
                stateDays[s.kind] = dayStart
                // The delta, not the running total: the health store sums cumulative types.
                ingested += delta
            }
            sampleDao.insertSamples(toInsert)
            pullHealthMarksBehind(ingested)

            // Only the kinds whose cursor moved.
            val advanced = staged.advanced
            sampleDao.upsertCursors(
                advanced.advancedKinds(since = cursor).mapNotNull { kind ->
                    advanced.last(kind)?.let { StoredCursorEntity(kindRaw = kind.rawValue, last = it) }
                },
            )
            ingested
        }

    /**
     * Keeps readings measured live — a settled heart rate, the last blood oxygen, a nightly skin
     * temperature — OUTSIDE the sync cursor, in one transaction, and returns what was stored. The
     * cursor is forward-only: a reading taken now would make the next drain drop every older sample
     * the ring still holds (upstream's fix after the pin; PORTING.md D-293). Instead a reading is
     * skipped when a sample of its kind is already stored at its start (to the stored millisecond),
     * so a re-sent reading is kept once; the first reading at a start wins. Implausible readings are
     * dropped by the same check as [ingest]. Only [LIVE_KINDS] are taken; anything else throws
     * [IllegalArgumentException], writing nothing.
     */
    suspend fun insertLiveSamples(samples: List<QuantitySample>, now: Instant): List<QuantitySample> {
        samples.firstOrNull { it.kind !in LIVE_KINDS }?.let { throw IllegalArgumentException("${it.kind} is not a live reading kind") }
        return db.withWriteTransaction {
            val stored = ArrayList<QuantitySample>(samples.size)
            for (s in samples.map(::toStoredPrecision)) {
                if (plausibility(s, now) != Plausibility.PLAUSIBLE) continue
                if (sampleDao.countAt(s.kind.rawValue, s.start) > 0) continue
                sampleDao.insertSamples(listOf(StoredSampleEntity.of(s)))
                stored += s
            }
            // A reading stamped behind its kind's mark (the phone's clock behind the ring's) is
            // pending too, never taken as written.
            pullHealthMarksBehind(stored)
            stored
        }
    }

    /**
     * After an ingest or a live insert stored [stored]: a kind's Health Connect mark at or after the
     * oldest of them is pulled back to just before it, so the writer takes them. A live reading
     * (stored outside the cursor, [insertLiveSamples]) can put the mark ahead of a drain, and a
     * drain's marked samples ahead of a live reading stamped by a slower clock; the samples written again
     * carry the same ids, so Health Connect replaces them (PORTING.md D-294).
     */
    private suspend fun pullHealthMarksBehind(stored: List<QuantitySample>) {
        val marks = healthMarks()
        val pulled = stored.filter { it.kind in HEALTH_MIRRORED_KINDS }.groupBy { it.kind }.mapNotNull { (kind, rows) ->
            val oldest = rows.minOf { it.start }
            val mark = marks.last(kind) ?: return@mapNotNull null
            if (oldest > mark) null else StoredCursorEntity(kindRaw = HEALTH_CURSOR_PREFIX + kind.rawValue, last = oldest.minusMillis(1))
        }
        if (pulled.isNotEmpty()) sampleDao.upsertCursors(pulled)
    }

    /**
     * Announces changes to the stored readings: one emission when collected, then one after every
     * committed write to a table in [READING_TABLES], from any writer over this database (Room's
     * table triggers, so a new writer is covered without being wired here). Each emission names the
     * tables that changed. Writers over a SECOND database opened on the same file are not seen —
     * the app keeps one database per process. Bookkeeping rows (`store_kv`, cursors) never emit.
     */
    fun changes(): Flow<Set<String>> = db.invalidationTracker.createFlow(*READING_TABLES.toTypedArray(), emitInitialState = true)

    /** Stored samples of [kind] with `from <= start < to`, oldest first. */
    suspend fun samples(kind: MetricKind, from: Instant, to: Instant): List<QuantitySample> =
        sampleDao.samples(kind.rawValue, from, to).mapNotNull { it.toSample() }

    /** The newest stored sample of [kind], or null (the launch screen's last known heart rate). */
    suspend fun latestSample(kind: MetricKind): QuantitySample? = sampleDao.latestSample(kind.rawValue)?.toSample()

    /** The newest stored sample of [kind] strictly before [before], or null. */
    suspend fun latestSample(kind: MetricKind, before: Instant): QuantitySample? =
        sampleDao.latestSampleBefore(kind.rawValue, before)?.toSample()

    /** The oldest stored sample of [kind] strictly after [after], or null. */
    suspend fun earliestSample(kind: MetricKind, after: Instant): QuantitySample? =
        sampleDao.earliestSampleAfter(kind.rawValue, after)?.toSample()

    /** The oldest stored sample of [kind], or null when none is kept. */
    suspend fun earliestSample(kind: MetricKind): QuantitySample? = sampleDao.earliestSample(kind.rawValue)?.toSample()

    /** Stored samples of [kind] with `start >= since` and a value above zero, oldest first. */
    suspend fun recentSamples(kind: MetricKind, since: Instant): List<QuantitySample> =
        sampleDao.recentSamples(kind.rawValue, since).mapNotNull { it.toSample() }

    /**
     * Adds a step [delta] read off the ring at [day] to that local day's total in [zone], and keeps
     * the delta with its window — `[windowStart, day]`, or the whole day so far when [windowStart]
     * is null — in one transaction. A delta of zero or less writes nothing. A total that would
     * overflow fails the write.
     */
    suspend fun addDailySteps(delta: Long, day: Instant, windowStart: Instant? = null, now: Instant, zone: ZoneId) {
        if (delta <= 0) return
        val dayStart = startOfDay(day, zone)
        db.withWriteTransaction {
            val existing = dailyDao.dailyOn(dayStart)
            if (existing != null) {
                dailyDao.updateDaily(existing.copy(steps = Math.addExact(existing.steps, delta), updatedAt = now))
            } else {
                dailyDao.insertDaily(StoredDailyEntity(day = dayStart, steps = delta, updatedAt = now))
            }
            dailyDao.insertStepSample(StoredStepSampleEntity(start = windowStart ?: dayStart, end = day, delta = delta))
        }
    }

    /** The step total of [day]'s local day in [zone]; 0 when nothing is stored for it. */
    suspend fun todaySteps(day: Instant, zone: ZoneId): Long = dailyDao.dailyOn(startOfDay(day, zone))?.steps ?: 0

    /** Step deltas with `from <= start < to`, oldest first. */
    suspend fun stepSamples(from: Instant, to: Instant): List<StepSample> = dailyDao.stepSamples(from, to).map { it.toStepSample() }

    /**
     * Local [day]'s activity inputs in [zone] ([DayActivityInputs]): the one reader the Health
     * Connect energy writer and Today's Calories card and goal rings share, so the two can never
     * price a day differently. Every bound is a range read on its table's time index, all in one
     * read transaction, so a sync committing meanwhile is seen whole or not at all.
     */
    suspend fun dayActivityInputs(day: LocalDate, zone: ZoneId): DayActivityInputs = db.withReadTransaction {
        val dayStart = day.atStartOfDay(zone).toInstant()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        val nights = SleepStore(db).sleepSummaries(day.minusDays(2).atStartOfDay(zone).toInstant(), day.plusDays(2).atStartOfDay(zone).toInstant())
        DayActivityInputs(
            day = day,
            heartRate = samples(MetricKind.HEART_RATE, dayStart, dayEnd).map { HRSample(it.value.toInt(), it.start, it.end) },
            steps = dailyDao.dailyOn(dayStart)?.steps,
            stepWindows = stepSamples(dayStart.minusSeconds(DayActivityInputs.STEP_WINDOW_LOOKBACK_SECONDS), dayEnd)
                .map { StepWindow(it.start, it.end, it.delta.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) },
            // The window the night shows: the wearer's edited times once edited (their edit is the truth), else the recorded ones.
            sleepWindow = nights.filter { it.currentInBedEnd.isAfter(it.currentInBedStart) && !it.currentInBedEnd.isBefore(dayStart) && it.currentInBedEnd.isBefore(dayEnd) }
                .maxByOrNull { it.currentInBedEnd }?.let { DateInterval(it.currentInBedStart, it.currentInBedEnd) },
        )
    }

    /**
     * The step deltas not yet written to Health Connect, every day, oldest first (ties in row order),
     * each with its row id (upstream `pendingStepSamples`, LocalStore.swift:3083-3088). Moves
     * nothing: call [markStepSamplesWritten] with the rows Health Connect accepted.
     */
    suspend fun pendingStepSampleRows(): List<StoredStepRow> =
        dailyDao.pendingStepSamples().map { StoredStepRow(it.id, it.toStepSample()) }

    /** Whether a step delta not yet written starts at or before [upTo], without reading them. */
    suspend fun hasPendingStepSamples(upTo: Instant): Boolean = dailyDao.hasPendingStepSamples(upTo)

    /** As [stepSamples], each with its row id: rows that share a start are told apart by it. */
    suspend fun stepSampleRows(from: Instant, to: Instant): List<StoredStepRow> =
        dailyDao.stepSamples(from, to).map { StoredStepRow(it.id, it.toStepSample()) }

    /** Marks the step deltas with these row ids written to Health Connect, in one statement; unknown ids are ignored. */
    suspend fun markStepSamplesWritten(ids: List<Long>) {
        if (ids.isEmpty()) return
        db.withWriteTransaction { ids.chunked(MAX_IDS_PER_STATEMENT).forEach { dailyDao.markStepSamplesWritten(it) } }
    }

    /** The newest day's step total, or null. */
    suspend fun latestDaily(): DailySteps? = dailyDao.recentDailies(limit = 1).firstOrNull()?.toDailySteps()

    /** At most [limit] day totals, newest day first. */
    suspend fun recentDailies(limit: Int = 14): List<DailySteps> = dailyDao.recentDailies(limit).map { it.toDailySteps() }

    /** Day totals whose day starts in `[from, to)`, oldest first. */
    suspend fun dailies(from: Instant, to: Instant): List<DailySteps> = dailyDao.dailies(from, to).map { it.toDailySteps() }

    /**
     * Keeps one daytime skin-temperature reading (a plain append: readings are timestamped).
     * Throws [IllegalArgumentException], writing nothing, for NaN or ±∞ (SQLite would bind NaN
     * as NULL and fail the write; ±∞ is no temperature).
     */
    suspend fun recordDaytimeTemperature(celsius: Double, at: Instant) {
        require(celsius.isFinite()) { "daytime temperature $celsius is not a finite number" }
        dailyDao.insertDaytimeTemp(StoredDaytimeTempEntity(time = at, celsius = celsius))
    }

    /**
     * Once per store: deletes heart-rate samples whose value is below 30 or above 220 bpm (stored
     * before the decoder's band guard) and returns how many; null when it already ran. The purge
     * and its latch commit together, so a failed purge leaves no latch and runs again next time.
     * The stored value is compared as is (220.5 is deleted, though ingest keeps it), as upstream.
     */
    suspend fun purgeImplausibleHeartRateOnce(now: Instant): Int? =
        purgeOnce(HEART_RATE_PURGE_LATCH, now) {
            sampleDao.deleteHeartRatesOutside(
                MetricKind.HEART_RATE.rawValue,
                lowest = LiveHR.MIN_VALID_BPM.toDouble(),
                highest = LiveHR.MAX_VALID_BPM.toDouble(),
            )
        }

    /**
     * Once per store: deletes samples of any kind whose start is outside ingest's plausible window
     * for [now] (before the ring's counter epoch, or more than one day ahead) and returns how many;
     * null when it already ran. Latched like [purgeImplausibleHeartRateOnce].
     */
    suspend fun purgeImplausibleTimestampsOnce(now: Instant): Int? =
        purgeOnce(TIMESTAMP_PURGE_LATCH, now) {
            sampleDao.deleteSamplesOutside(floor = SYNC_EPOCH_INSTANT, ceiling = futureCeiling(now))
        }

    /**
     * Pulls back every cursor row stuck more than one day after [now] — the ingest cursor and the
     * health (`hk:`) watermark alike — to the newest stored sample of its kind at or before [now],
     * or deletes it when there is none, so the next sync takes the backlog again. Runs on every
     * launch (not latched, as upstream); returns how many rows it changed. One transaction.
     *
     * Only the `hk:` prefix is stripped before the sample lookup, as upstream: any other watermark
     * row stuck in the future finds no sample of its key and is deleted.
     */
    suspend fun repairFutureSyncCursors(now: Instant): Int =
        db.withWriteTransaction {
            val stuck = sampleDao.allCursors().filter { it.last > futureCeiling(now) }
            for (row in stuck) {
                val bareKind = row.kindRaw.removePrefix(HEALTH_CURSOR_PREFIX)
                val latest = sampleDao.latestSampleAtOrBefore(bareKind, now)
                if (latest != null) {
                    sampleDao.upsertCursors(listOf(row.copy(last = latest.start)))
                } else {
                    sampleDao.deleteCursor(row.kindRaw)
                }
            }
            stuck.size
        }

    /**
     * Runs [purge] and writes its latch in one transaction, unless the latch is already set. A
     * latch holding anything but its set value counts as unset: the purges are idempotent, so
     * running one again costs a scan, never data.
     */
    private suspend fun purgeOnce(latch: String, now: Instant, purge: suspend () -> Int): Int? =
        db.withWriteTransaction {
            if (kvDao.get(latch)?.value == LATCH_SET) return@withWriteTransaction null
            val purged = purge()
            kvDao.upsert(StoreKvEntity(key = latch, value = LATCH_SET, updatedAt = now))
            purged
        }

    // The Health Connect watermark (upstream LocalStore.swift :1215-1233, :1358-1377): its own
    // `hk:<kind>` rows in the cursor table, apart from the ingest cursor, so storing a sample never
    // counts as writing it to Health Connect. Only the writer moves it, after a write was accepted.

    /**
     * Stored samples of every [HEALTH_MIRRORED_KINDS] kind newer than that kind's Health Connect
     * mark and above zero, oldest first (ties in row order). Moves nothing: call [markHealthWritten]
     * once Health Connect has accepted them.
     */
    suspend fun pendingHealthSamples(): List<QuantitySample> =
        HEALTH_MIRRORED_KINDS.flatMap { pendingHealthSamples(it) }.sortedBy { it.start }

    /** As [pendingHealthSamples], for one [kind]; empty for a kind that is not written from here. */
    suspend fun pendingHealthSamples(kind: MetricKind): List<QuantitySample> = pendingHealthSampleRows(kind).map { it.sample }

    /** Whether [pendingHealthSamples] of [kind] holds one starting at or before [upTo], without reading them. */
    suspend fun hasPendingHealthSamples(kind: MetricKind, upTo: Instant): Boolean {
        if (kind !in HEALTH_MIRRORED_KINDS) return false
        val mark = healthMarks().last(kind)
        return if (mark == null) sampleDao.hasPositiveUpTo(kind.rawValue, upTo) else sampleDao.hasPositiveBetween(kind.rawValue, mark, upTo)
    }

    /**
     * As [pendingHealthSamples] for one [kind], each with its row id: two stored rows of one kind may
     * share a start (the start is indexed, not unique), and the row id tells them apart for good.
     */
    suspend fun pendingHealthSampleRows(kind: MetricKind): List<StoredSampleRow> {
        if (kind !in HEALTH_MIRRORED_KINDS) return emptyList()
        val mark = healthMarks().last(kind)
        val rows = if (mark == null) sampleDao.positiveSamples(kind.rawValue) else sampleDao.positiveSamplesAfter(kind.rawValue, mark)
        return rows.mapNotNull { row -> row.toSample()?.let { StoredSampleRow(row.id, it) } }
    }

    /** Every stored sample of [kind] with `from <= start < until`, any value, with its row id, oldest first (ties in row order). */
    suspend fun sampleRows(kind: MetricKind, from: Instant, until: Instant): List<StoredSampleRow> =
        sampleDao.samples(kind.rawValue, from, until).mapNotNull { row -> row.toSample()?.let { StoredSampleRow(row.id, it) } }

    /**
     * Moves each kind's Health Connect mark to the newest start among [samples] of that kind —
     * forward only, never back — in one transaction. Pass only what Health Connect accepted. Kinds
     * that are not written from the store (steps, energy, sleep) move no mark.
     */
    suspend fun markHealthWritten(samples: List<QuantitySample>) = markHealthWritten(samples, seenUpToRow = null)

    /**
     * The highest sample row id stored so far (0 for none). A writer reads it before it reads what
     * is pending and hands it back to [markHealthWritten]: a row stored after it is one the writer
     * cannot have sent.
     */
    suspend fun sampleRowWatermark(): Long = sampleDao.maxSampleId() ?: 0L

    /**
     * As [markHealthWritten], for a writer that read what is pending after [seenUpToRow]
     * ([sampleRowWatermark]): a kind's mark never passes a positive sample stored after that row (a
     * drain or a live reading that landed while the writer was sending), it stops just before the
     * oldest such sample, which stays pending for the next write. Null checks nothing.
     */
    suspend fun markHealthWritten(samples: List<QuantitySample>, seenUpToRow: Long?) {
        val mirrored = samples.filter { it.kind in HEALTH_MIRRORED_KINDS }
        if (mirrored.isEmpty()) return
        db.withWriteTransaction {
            val marks = healthMarks()
            val moved = mirrored.groupBy { it.kind }.mapNotNull { (kind, ofKind) ->
                val newest = ofKind.maxOf { it.start.toStoredMillis() }
                val unseen = seenUpToRow?.let { sampleDao.oldestPositiveAddedAfter(kind.rawValue, it, newest) }
                val target = unseen?.let { minOf(newest, it.start.minusMillis(1)) } ?: newest
                val current = marks.last(kind)
                if (current != null && target <= current) null else StoredCursorEntity(kindRaw = HEALTH_CURSOR_PREFIX + kind.rawValue, last = target)
            }
            if (moved.isNotEmpty()) sampleDao.upsertCursors(moved)
        }
    }

    // The sleep mark (upstream LocalStore.swift :1239-1279): the ingest-namespace `sleep` cursor row,
    // NOT an `hk:` row, as upstream. Health Connect keeps a night as one record, so the writer never
    // sends what [pendingHealthSleep] clips (that would replace the night with its tail); it moves the
    // mark after a night it wrote whole, and the edit bookkeeping reads it.

    /**
     * The segments of a night still to be written, judged against the sleep mark: none when the
     * night's latest end is not after the mark; with a mark inside the night, only what lies past
     * it, a segment crossing it clipped to start there. Moves nothing.
     */
    suspend fun pendingHealthSleep(segments: List<SleepSegment>): List<SleepSegment> {
        val latest = segments.maxOfOrNull { it.end.toStoredMillis() } ?: return emptyList()
        val last = sampleDao.allCursors().firstOrNull { it.kindRaw == MetricKind.SLEEP.rawValue }?.last
            ?: return segments
        if (latest <= last) return emptyList()
        return segments.mapNotNull { s ->
            val start = maxOf(s.start, last)
            if (s.end > start) SleepSegment(start, s.end, s.stage, s.provenance) else null
        }
    }

    /** Moves the sleep mark to the latest end of [segments] (forward only). Only what Health Connect accepted. */
    suspend fun markSleepWritten(segments: List<SleepSegment>) {
        val latest = segments.maxOfOrNull { it.end } ?: return
        forceSleepCursorAtLeast(latest)
    }

    /** Moves the sleep mark to [date] when it is later than the mark; never back. One transaction. */
    suspend fun forceSleepCursorAtLeast(date: Instant) {
        val at = date.toStoredMillis()
        db.withWriteTransaction {
            val last = sampleDao.allCursors().firstOrNull { it.kindRaw == MetricKind.SLEEP.rawValue }?.last
            if (last == null || at > last) sampleDao.upsertCursors(listOf(StoredCursorEntity(MetricKind.SLEEP.rawValue, at)))
        }
    }

    /** The Health Connect marks, from the `hk:` rows, keyed by bare kind. */
    private suspend fun healthMarks(): SyncCursor =
        SyncCursor(
            sampleDao.allCursors()
                .filter { it.kindRaw.startsWith(HEALTH_CURSOR_PREFIX) }
                .associate { it.kindRaw.removePrefix(HEALTH_CURSOR_PREFIX) to it.last },
        )

    /** Daytime readings with `from <= time < to`, oldest first. */
    suspend fun daytimeTemperatures(from: Instant, to: Instant): List<DaytimeTemperature> =
        dailyDao.daytimeTemps(from, to).map { it.toDaytimeTemperature() }

    private suspend fun storeCursorRows(): List<StoredCursorEntity> =
        sampleDao.allCursors().filter { !it.kindRaw.startsWith(HEALTH_CURSOR_PREFIX) && !it.kindRaw.startsWith(EXPORT_CURSOR_PREFIX) }

    private fun cursorOf(rows: List<StoredCursorEntity>) = SyncCursor(rows.associate { it.kindRaw to it.last })

    /**
     * The counter state just before [before]: the previous raw reading of [kind] (any day), and the
     * day total of the newest earlier sample on the same local day (upstream `cumulativeState`).
     */
    private suspend fun cumulativeState(kind: MetricKind, before: Instant, zone: ZoneId): CumulativeMetricState {
        val previous = sampleDao.latestSampleBefore(kind.rawValue, before)
        val previousRaw = previous?.let { it.rawValue ?: it.value }
        val dayStart = startOfDay(before, zone)
        val nextDay = before.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        val latestToday = sampleDao.latestSampleWithin(kind.rawValue, dayStart, nextDay, before)
        if (latestToday != null) {
            latestToday.dailyTotal?.let { return CumulativeMetricState(previousRawValue = previousRaw, dailyTotal = it) }
            if (!latestToday.isDelta) {
                return CumulativeMetricState(previousRawValue = previousRaw, dailyTotal = latestToday.rawValue ?: latestToday.value)
            }
        }
        return CumulativeMetricState(previousRawValue = previousRaw)
    }

    private enum class Plausibility { PLAUSIBLE, BAD_TIMESTAMP, BAD_HEART_RATE, BAD_VALUE }

    /**
     * The one plausibility check behind [previewIngest] and [ingest] (upstream `isPlausible`):
     * `start` no earlier than the ring's counter epoch and no later than one day after [now]; a
     * heart rate whose truncated value is in [LiveHR.VALID_BPM]. A NaN or infinite heart rate is
     * implausible (it truncates to 0 or an `Int` bound here; upstream traps). A NaN or infinite
     * value of any other kind is implausible too: SQLite binds NaN as NULL, which the value
     * column refuses, so one such sample would fail the whole batch on every sync.
     */
    private fun plausibility(s: QuantitySample, now: Instant): Plausibility {
        if (s.start < SYNC_EPOCH_INSTANT || s.start > futureCeiling(now)) return Plausibility.BAD_TIMESTAMP
        if (s.kind == MetricKind.HEART_RATE && s.value.toInt() !in LiveHR.VALID_BPM) return Plausibility.BAD_HEART_RATE
        if (!s.value.isFinite()) return Plausibility.BAD_VALUE
        return Plausibility.PLAUSIBLE
    }

    companion object {
        /**
         * The kinds written to Health Connect straight from the stored samples (upstream
         * `healthMirroredKinds`). Steps, active energy and sleep take their own paths.
         */
        val HEALTH_MIRRORED_KINDS: List<MetricKind> =
            listOf(MetricKind.HEART_RATE, MetricKind.HRV_SDNN, MetricKind.SPO2, MetricKind.RESPIRATORY_RATE, MetricKind.TEMPERATURE)

        /** The kinds [insertLiveSamples] takes: what the app measures live and keeps (upstream persists these three). */
        val LIVE_KINDS: Set<MetricKind> = setOf(MetricKind.HEART_RATE, MetricKind.SPO2, MetricKind.TEMPERATURE)

        /** The tables of ring readings [changes] watches: samples, daily steps and their deltas, daytime temperatures, nights, naps. */
        val READING_TABLES: List<String> =
            listOf("stored_sample", "stored_daily", "stored_step_sample", "stored_daytime_temp", "stored_sleep_summary", "stored_nap")

        /** Row ids bound in one statement: well under SQLite's 999 host parameters. */
        private const val MAX_IDS_PER_STATEMENT = 500

        /** Cursor rows of the health-store writer share the table; they are not the ingest cursor. */
        private const val HEALTH_CURSOR_PREFIX = "hk:"

        /** Cursor rows of the export watermark share the table; they are not the ingest cursor. */
        private const val EXPORT_CURSOR_PREFIX = "export:"

        /** Clock-skew tolerance: a sample up to one day in the future is kept. */
        private const val FUTURE_TOLERANCE_SECONDS = 86_400L

        private val SYNC_EPOCH_INSTANT: Instant = Instant.ofEpochSecond(Command.SYNC_EPOCH)

        /** One-time latch of the heart-rate purge, in `store_kv` (upstream's UserDefaults key). */
        private const val HEART_RATE_PURGE_LATCH = "store.purgedImplausibleHR.v1"

        /** One-time latch of the timestamp purge, in `store_kv` (upstream's UserDefaults key). */
        private const val TIMESTAMP_PURGE_LATCH = "store.purgedImplausibleTimestamps.v1"

        /** A latch's stored value once set (a JSON `true`, as every `store_kv` value is JSON text). */
        private const val LATCH_SET = "true"

        /**
         * The latest plausible sample start for [now], one day ahead (clock skew): shared by the
         * ingest check, the timestamp purge and the cursor repair.
         */
        private fun futureCeiling(now: Instant): Instant = now.plusSeconds(FUTURE_TOLERANCE_SECONDS)

        /** The sample with both times cut to the whole milliseconds the store keeps. */
        private fun toStoredPrecision(s: QuantitySample): QuantitySample {
            val start = s.start.toStoredMillis()
            val end = s.end.toStoredMillis()
            return if (start == s.start && end == s.end) s else s.copy(start = start, end = end)
        }
    }
}

/**
 * The first instant of [t]'s local day in [zone] (Foundation's `startOfDay(for:)`): on a day whose
 * midnight the zone skips, the first instant that exists. Shared by [LocalStore] and [SleepStore].
 */
internal fun startOfDay(t: Instant, zone: ZoneId): Instant = t.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
