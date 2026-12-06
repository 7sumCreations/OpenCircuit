package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.today.TodayNight
import io.github.opencircuit.app.today.TodayRepository
import io.github.opencircuit.app.today.TodayTrends
import io.github.opencircuit.app.today.TodayWindowInputs
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.ExportCoverageWitness
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.OvernightAverages
import io.github.opencircuit.ringkit.SkinTempBaseline
import io.github.opencircuit.ringkit.SleepConfidence
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.store.BlobStore
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreDatabase
import io.github.opencircuit.store.StoredNight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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
    /** What is read beside the night (overnight means, skin, naps, coverage, the strip); null when it was not read. */
    val detail: SleepDetail? = null,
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

    /** As [load], with the night strip reaching [stripBack] days before the night shown. */
    suspend fun load(day: LocalDate?, zone: ZoneId, stripBack: Int): SleepStored = load(day, zone)

    /**
     * The nightly values the trend cards read: the last [TREND_DAYS] days ending on the newest
     * stored night, or null when no night is stored. A source with no trends gives null.
     */
    suspend fun trends(zone: ZoneId): SleepTrendsData? = null

    companion object {
        /** The longest trend range, and so how many days one read covers. */
        const val TREND_DAYS = 30
    }
}

/**
 * The Sleep tab's reads over the app's one database: one indexed night row (or the newest), the
 * night's own readings, and a window of days for the strip — never the whole history. Refreshing
 * follows the store the way Today's does — the store's own change announcements, turned into one
 * revision per settled burst — so a write from any writer reaches it.
 *
 * [ringIds] names the rings whose epoch archives join the recording-edge reads (the remembered
 * ring's); none means the store's own answers alone.
 */
class SleepRepository(
    private val database: suspend () -> StoreDatabase,
    private val io: CoroutineContext = Dispatchers.IO,
    private val settle: Duration = TodayRepository.SETTLE,
    private val ringIds: () -> List<String> = { emptyList() },
) : SleepSource {

    override fun revisions(): Flow<Long> = TodayRepository.revisions(TodayRepository.storeChanges(database), settle)

    override suspend fun load(day: LocalDate?, zone: ZoneId): SleepStored = load(day, zone, STRIP_BACK_DAYS)

    override suspend fun load(day: LocalDate?, zone: ZoneId, stripBack: Int): SleepStored = withContext(io) {
        val db = database()
        val sleep = SleepStore(db)
        val newest = sleep.latestSleepSummary()
        val shown = if (day == null) {
            newest
        } else {
            val from = day.atStartOfDay(zone).toInstant()
            sleep.sleepSummaries(from, day.plusDays(1).atStartOfDay(zone).toInstant()).firstOrNull()
        }
        val center = day ?: shown?.let { LocalDate.ofInstant(it.night, zone) }
        val detail = if (newest == null || center == null) null else detail(db, sleep, shown, newest, center, zone, stripBack.coerceAtLeast(1))
        SleepStored(night = shown?.let(SleepNightInput::of), newestNight = newest?.night, day = day, detail = detail)
    }

    /**
     * One bounded read per kind per night, never a day's worth of readings: the nights of the last
     * [SleepSource.TREND_DAYS] days ending on the newest, each with the readings inside its own
     * in-bed window, rolled up the way Today rolls its nights up.
     */
    override suspend fun trends(zone: ZoneId): SleepTrendsData? = withContext(io) {
        val db = database()
        val sleep = SleepStore(db)
        val newest = sleep.latestSleepSummary() ?: return@withContext null
        val endDay = LocalDate.ofInstant(newest.night, zone)
        val first = endDay.minusDays(SleepSource.TREND_DAYS - 1L).atStartOfDay(zone).toInstant()
        val end = endDay.plusDays(1).atStartOfDay(zone).toInstant()
        val nights = sleep.sleepSummaries(first, end)
        val local = LocalStore(db)
        val windows = nights
            .filter { it.currentInBedStart.isAfter(SleepEdit.DISTANT_PAST) && it.currentInBedEnd.isAfter(it.currentInBedStart) }
            .map { it.currentInBedStart to it.currentInBedEnd }
        // The window is closed at both ends; the store's range read is half open.
        suspend fun readings(kind: MetricKind) = windows.flatMap { (from, to) -> local.samples(kind, from, to.plusMillis(1)) }
        val inputs = TodayWindowInputs(
            nights = nights.map { TodayNight(it.night, it.asleepMin, it.sleepScore, it.stressScore, it.skinTempC, it.currentInBedStart, it.currentInBedEnd) },
            hr = readings(MetricKind.HEART_RATE),
            hrv = readings(MetricKind.HRV_SDNN),
            spo2 = readings(MetricKind.SPO2),
            rr = readings(MetricKind.RESPIRATORY_RATE),
        )
        SleepTrendsData(TodayTrends.of(inputs, zone).points, endDay)
    }

    private suspend fun detail(
        db: StoreDatabase,
        sleep: SleepStore,
        shown: StoredNight?,
        newest: StoredNight,
        center: LocalDate,
        zone: ZoneId,
        stripBack: Int,
    ): SleepDetail {
        val local = LocalStore(db)
        val newestDay = LocalDate.ofInstant(newest.night, zone)
        val from = center.minusDays(stripBack.toLong())
        val to = maxOf(center, minOf(newestDay, center.plusDays(STRIP_FORWARD_DAYS)))
        // One windowed read feeds the strip and the skin temperature's earlier nights.
        val readFrom = minOf(from, center.minusDays(SKIN_BASELINE_DAYS))
        val window = sleep.sleepSummaries(readFrom.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant())
        val stripNights = window.filter { !LocalDate.ofInstant(it.night, zone).isBefore(from) }
        val windowStart = from.atStartOfDay(zone).toInstant()
        val anchor = shown?.night ?: center.atStartOfDay(zone).toInstant()
        val previous = window.lastOrNull { it.night < anchor }?.night ?: neighbour(sleep, windowStart, before = true)
        val next = window.firstOrNull { it.night > anchor }?.night ?: neighbour(sleep, to.plusDays(1).atStartOfDay(zone).toInstant(), before = false)
        val strip = SleepStripData(
            nights = stripNights.map { StripNight(it.night, it.asleepMin) },
            from = from,
            to = to,
            previous = previous,
            next = next,
            hasEarlier = sleep.nightCount(Instant.EPOCH, windowStart) > 0,
        )
        val usable = shown != null && shown.currentInBedEnd.isAfter(shown.currentInBedStart) && shown.currentInBedStart.isAfter(SleepEdit.DISTANT_PAST)
        return SleepDetail(
            overnight = if (usable) overnight(local, shown!!.currentInBedStart, shown.currentInBedEnd) else Overnight(),
            skin = skin(shown, window, zone),
            naps = sleep.naps(center.atStartOfDay(zone).toInstant(), zone).sortedBy { it.effectiveStart }.map {
                NapInput(it.effectiveStart, it.effectiveEnd, it.asleepMin, it.isManuallyAdded, it.isManuallyEdited, key = it.start)
            },
            coverage = if (usable) coverage(db, local, shown!!.currentInBedStart, shown.currentInBedEnd) else null,
            strip = strip,
        )
    }

    /** The nearest stored night before [at] (or at and after it), found by widening the window until one is hit. */
    private suspend fun neighbour(sleep: SleepStore, at: Instant, before: Boolean): Instant? {
        var span = NEIGHBOUR_FIRST_SPAN_DAYS
        while (span <= NEIGHBOUR_LAST_SPAN_DAYS) {
            val from = if (before) at.minus(span, ChronoUnit.DAYS) else at
            val to = if (before) at else at.plus(span, ChronoUnit.DAYS)
            if (sleep.nightCount(from, to) > 0) {
                val nights = sleep.sleepSummaries(from, to)
                return if (before) nights.last().night else nights.first().night
            }
            span *= 2
        }
        return null
    }

    private suspend fun overnight(local: LocalStore, start: Instant, end: Instant): Overnight {
        // The window is closed at both ends; the store's range read is half open.
        val window = DateInterval(start, end)
        suspend fun mean(kind: MetricKind): Double? =
            OvernightAverages.mean(local.samples(kind, start, end.plusMillis(1)).map { OvernightAverages.Point(it.value, it.start) }, window)
        return Overnight(
            heartRate = mean(MetricKind.HEART_RATE),
            hrv = mean(MetricKind.HRV_SDNN),
            spo2 = mean(MetricKind.SPO2),
            respiratory = mean(MetricKind.RESPIRATORY_RATE),
        )
    }

    private fun skin(shown: StoredNight?, window: List<StoredNight>, zone: ZoneId): SkinInput {
        val anyTemp = window.any { it.skinTempC > 0 }
        val tonight = shown?.skinTempC?.takeIf { it > 0 } ?: return SkinInput(anyNightHasTemp = anyTemp)
        val prior = window.filter { it.night < shown.night && it.skinTempC > 0 }.map { SkinTempBaseline.NightlyTemp(it.night, it.skinTempC) }
        val report = SkinTempBaseline.report(tonight, prior, previousNight = prior.lastOrNull()?.celsius)
        val usual = report.baselineC
        val fortnight = shown.night.minus(OFFSET_CHART_DAYS - 1, ChronoUnit.DAYS)
        val offsets = if (usual == null) emptyList() else window.filter { it.skinTempC > 0 && it.night <= shown.night && it.night >= fortnight }
            .map { SkinOffset(it.night, it.skinTempC - usual) }
        return SkinInput(tonight, report.baselineC, report.offsetC, report.band, offsets, anyTemp)
    }

    /** The three single-row reads, the archive of each ring, and the bounded read of the readings just after waking. */
    private suspend fun coverage(db: StoreDatabase, local: LocalStore, start: Instant, end: Instant): SleepConfidence.Coverage {
        val archives = ringIds().map { BlobStore(db).loadEpochArchive(it).records }
        val edges = ExportCoverageWitness.edges(
            archives = archives,
            storedLastBeforeStart = local.latestSample(MetricKind.HEART_RATE, start)?.start,
            storedFirstAfterEnd = local.earliestSample(MetricKind.HEART_RATE, end)?.start,
            storedEarliestRetained = local.earliestSample(MetricKind.HEART_RATE)?.start,
            inBedStart = start,
            inBedEnd = end,
        )
        val postWake = local.samples(MetricKind.HEART_RATE, end, end.plusSeconds(POST_WAKE_SECONDS)).map { it.start }
        return SleepCoverage.of(edges, postWake)
    }

    companion object {
        /** Days before the night shown that the strip loads first. */
        const val STRIP_BACK_DAYS = 30

        /** Days after the night shown that the strip loads (never past the newest stored night). */
        private const val STRIP_FORWARD_DAYS = 30L

        /** The skin temperature's usual is the mean of up to this many earlier nights. */
        private const val SKIN_BASELINE_DAYS = 31L

        /** The skin chart shows the last two weeks. */
        private const val OFFSET_CHART_DAYS = 14L

        /** The readings kept after waking that decide the trailing edge: the run walked past the edge is at most five minutes. */
        private const val POST_WAKE_SECONDS = 300L

        private const val NEIGHBOUR_FIRST_SPAN_DAYS = 64L
        private const val NEIGHBOUR_LAST_SPAN_DAYS = 8_192L
    }
}
