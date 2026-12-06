package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.BulkRecord
import io.github.opencircuit.ringkit.BulkSleep
import io.github.opencircuit.ringkit.DateInterval
import io.github.opencircuit.ringkit.MeasuredCoverage
import io.github.opencircuit.ringkit.NightStager
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepProvenance
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.ringkit.TemperatureSample
import io.github.opencircuit.store.StoredNight
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Where a wearer's night edit takes its base timeline and its coverage from, and the one validation
 * every edit passes. Pure: the archive, temperatures and recent nights are parameters.
 *
 * Two sources, one rule set:
 * - When the epoch archive still covers the night (its records give a trusted coverage over the
 *   recorded window), the night is re-staged from the archive scoped to the edit bounds and the edit
 *   recomputed over it with the coverage of the WHOLE archive — exactly as upstream's
 *   `RingSession.applySleepEdit` does.
 * - Otherwise (the archive keeps only about the last night or two) the base is the ring's own stored
 *   recording — the night's recorded timeline, or the timeline of a never-edited night — and the
 *   coverage is built from that recording's measured spans. The bounds then take no data coverage.
 *   A night with no recording of its own is the wearer's whole window, which [Base] reports so the
 *   notice can say it. Never reading a missing archive as "nothing was recorded" is what keeps an
 *   edited old night from publishing 0 asleep minutes.
 *
 * The picker's bounds ([Sheet.bounds]) and the validator ([Sheet.validate]) are the same
 * `SleepEdit` functions over the same inputs, anchored to the RECORDED times (the widened recorded
 * window, which no edit moves), so repeated edits cannot walk the limits outward.
 */
object SleepEditSource {

    /** The shortest asleep window an edit may assert (upstream's `minDuration: 30 * 60`). */
    val MIN_ASLEEP: Duration = Duration.ofMinutes(30)

    /** Records kept either side of the edit bounds when the archive is scoped to the night (upstream `archiveMargin`). */
    private val ARCHIVE_MARGIN: Duration = Duration.ofMinutes(30)

    /**
     * The part of a stored night an edit reads. [recorded] is the window edits are clamped within —
     * the recorded one widened by any fuller staging kept since, never by an edit; [current] is what
     * the night shows now.
     */
    data class Night(
        val night: Instant,
        val recorded: SleepEdit.RecordedWindow,
        val current: SleepEdit.Times,
        val isEdited: Boolean,
        val hypnogram: List<SleepSegment>,
        val recordedHypnogram: List<SleepSegment>,
    ) {
        companion object {
            fun of(stored: StoredNight): Night = Night(
                night = stored.night,
                recorded = stored.clampWindow,
                current = SleepEdit.Times(stored.currentInBedStart, stored.currentOnset, stored.currentWake),
                isEdited = stored.isManuallyEdited,
                hypnogram = stored.hypnogram,
                recordedHypnogram = stored.recordedHypnogram,
            )
        }
    }

    /** Where the edit's base timeline comes from. */
    enum class Base {
        /** Re-staged from the epoch archive, which still covers the night. */
        ARCHIVE,

        /** The ring's stored recording of the night; the archive no longer covers it. */
        STORED_RECORDING,

        /** No recording of the night is held: the wearer's whole window is their assertion. */
        WHOLE_WINDOW_ASSERTED,
    }

    /**
     * What an edit sheet offers for one night: the recorded anchors, the data coverage (null when the
     * archive does not cover the night), the night's current window (always selectable) and the base.
     */
    data class Sheet(
        val recordedOnset: Instant,
        val recordedWake: Instant,
        val dataCoverage: DateInterval?,
        val existingEdit: DateInterval?,
        val base: Base,
    ) {
        /** The span the edited in-bed window may occupy — what the picker offers. */
        val bounds: SleepEdit.Bounds get() = SleepEdit.bounds(recordedOnset, recordedWake, dataCoverage, existingEdit)

        /** Why [times] cannot be saved, or null when they can: the same inputs as [bounds]. */
        fun validate(times: SleepEdit.Times): SleepEdit.Invalid? =
            SleepEdit.validate(times, recordedOnset, recordedWake, MIN_ASLEEP, dataCoverage, existingEdit)
    }

    /** What a save computed. */
    sealed interface Outcome {
        /** The times fail validation; nothing to store. */
        data class Rejected(val reason: SleepEdit.Invalid) : Outcome

        /** The times are the night's current ones to the picker minute; nothing to store. */
        data object Unchanged : Outcome

        /** The recompute produced no timeline; nothing to store. */
        data object NothingStaged : Outcome

        /** The edit to store: its times, timeline and minutes, and the base it came from. */
        data class Edit(val times: SleepEdit.Times, val segments: List<SleepSegment>, val summary: SleepStaging.Summary, val base: Base) : Outcome
    }

    /** The sheet for [night] given the epoch [archive] held now. */
    fun open(night: Night, archive: List<BulkRecord>): Sheet {
        val (onset, wake) = anchors(night.recorded)
        val existing = if (night.current.sleepWake > night.current.inBedStart) DateInterval(night.current.inBedStart, night.current.sleepWake) else null
        val coversNight = wake > onset && MeasuredCoverage.ofRecords(archive).trusted(DateInterval(onset, wake)) != null
        if (coversNight) {
            val coverage = SleepEdit.dataCoverage(archive.map { it.date() }, onset, wake)
            return Sheet(onset, wake, coverage, existing, Base.ARCHIVE)
        }
        val base = if (storedBase(night).isEmpty()) Base.WHOLE_WINDOW_ASSERTED else Base.STORED_RECORDING
        return Sheet(onset, wake, null, existing, base)
    }

    /**
     * The edit of [night] to [times], from the sheet the wearer was offered and the [archive] held at
     * save time. The base is decided again now (the archive may have moved since the sheet opened);
     * validation runs on the UNION of the sheet's data coverage and the live one, so the save honours
     * exactly what the wearer was offered and anything the archive gained since — never less.
     */
    fun save(
        night: Night,
        times: SleepEdit.Times,
        sheet: Sheet,
        archive: List<BulkRecord>,
        zone: ZoneId,
        temperatures: List<TemperatureSample> = emptyList(),
        recent: List<NightStager.RecentNight> = emptyList(),
    ): Outcome {
        val live = open(night, archive)
        val checked = live.copy(dataCoverage = union(live.dataCoverage, sheet.dataCoverage))
        checked.validate(times)?.let { return Outcome.Rejected(it) }
        if (SleepEdit.isSamePickerMinute(times.inBedStart, night.current.inBedStart, zone) &&
            SleepEdit.isSamePickerMinute(times.sleepOnset, night.current.sleepOnset, zone) &&
            SleepEdit.isSamePickerMinute(times.sleepWake, night.current.sleepWake, zone)
        ) {
            return Outcome.Unchanged
        }
        val segments = when (live.base) {
            Base.ARCHIVE -> {
                val bounds = checked.bounds
                val lo = bounds.earliest.minus(ARCHIVE_MARGIN)
                val hi = bounds.latest.plus(ARCHIVE_MARGIN)
                val scoped = archive.filter { val d = it.date(); d >= lo && d <= hi }
                val nightRecords = BulkSleep.latestNightRecords(scoped, zone, temperatures)
                val base = NightStager.stage(nightRecords, scoped, zone, temperatures, NightStager.personalBaseline(nightRecords, recent, zone))
                SleepEdit.recompute(base, times, coverage = MeasuredCoverage.ofRecords(archive))
            }
            Base.STORED_RECORDING -> {
                val base = storedBase(night)
                SleepEdit.recompute(base, times, coverage = recordingCoverage(base))
            }
            // No recording of the night is held: none of it was measured, so every span is the wearer's
            // own word. (With no coverage to split by, the recompute alone would call them measured.)
            Base.WHOLE_WINDOW_ASSERTED ->
                SleepEdit.recompute(emptyList(), times).map { SleepSegment(it.start, it.end, it.stage, SleepProvenance.ASSERTED) }
        }
        if (segments.isEmpty()) return Outcome.NothingStaged
        return Outcome.Edit(times, segments, SleepStaging.summary(segments), live.base)
    }

    /**
     * Upstream's anchors over the clamp window: the recorded onset (the in-bed start when none was
     * recorded) and the recorded wake (the in-bed end when it is not after the onset).
     */
    private fun anchors(recorded: SleepEdit.RecordedWindow): Pair<Instant, Instant> {
        val onset = if (recorded.sleepOnset > SleepEdit.DISTANT_PAST) recorded.sleepOnset else recorded.inBedStart
        val wake = if (recorded.sleepWake > onset) recorded.sleepWake else recorded.inBedEnd
        return onset to wake
    }

    /**
     * The ring's own reading of the night: its recorded timeline, else — for a night never edited —
     * its timeline. An edited night's timeline is an edit's output and is never a base: re-applying
     * an edit to its own output invents time.
     */
    private fun storedBase(night: Night): List<SleepSegment> = when {
        night.recordedHypnogram.isNotEmpty() -> night.recordedHypnogram
        !night.isEdited -> night.hypnogram
        else -> emptyList()
    }

    /**
     * The instants the stored recording says the ring measured: every span of it not labelled
     * proven-unmeasured. `MeasuredCoverage.fromProvenanceLabels` has no trusted read on purpose, so
     * the set is built here and `SleepEdit.recompute` applies the trusted read to it.
     */
    private fun recordingCoverage(base: List<SleepSegment>): MeasuredCoverage =
        MeasuredCoverage(base.filter { !it.provenance.isProvenUnmeasured }.map { DateInterval(it.start, it.end) })

    private fun union(a: DateInterval?, b: DateInterval?): DateInterval? = when {
        a == null -> b
        b == null -> a
        else -> DateInterval(minOf(a.start, b.start), maxOf(a.end, b.end))
    }
}
