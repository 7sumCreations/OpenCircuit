package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.health.EditedNightNotice
import io.github.opencircuit.ringkit.ExportCoverageWitness
import io.github.opencircuit.ringkit.MissedNight
import io.github.opencircuit.ringkit.SleepCaptureCoverage
import io.github.opencircuit.ringkit.SleepConfidence
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepWindow
import io.github.opencircuit.ringkit.SleepWindowCaption
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The wearer's manual sleep schedule: bed and wake as minutes since local midnight. */
data class SleepSchedule(
    val enabled: Boolean = false,
    val bedMinutes: Int = DEFAULT_BED_MINUTES,
    val wakeMinutes: Int = DEFAULT_WAKE_MINUTES,
) {
    companion object {
        /** 22:30. */
        const val DEFAULT_BED_MINUTES = 1350

        /** 06:30. */
        const val DEFAULT_WAKE_MINUTES = 390
    }
}

/** What a notice is about; the screen picks a glyph from it, never colour alone. */
enum class NoticeKind { UNSAVED, MISSED, NOT_SYNCED, CAPTURE, EDITED, BACK_EDGE, FRONT_EDGE, DURATION }

/** One line under the night. */
data class SleepNotice(val kind: NoticeKind, val text: String)

/** Everything the notices read. [coverage] is null when the night's edge reads could not be made. */
data class SleepNoticeInput(
    val night: SleepNightInput,
    val coverage: SleepConfidence.Coverage?,
    /** This is the newest stored night: only it can be "missed" or "not synced yet". */
    val isNewest: Boolean,
    val schedule: SleepSchedule,
    val now: Instant,
    val lastSyncAt: Instant?,
    /** Nights the last sync staged but could not save yet. */
    val nightsWaiting: Int,
    /** The app writes sleep to Health Connect now (the switch is on and the sleep permission granted). */
    val writesSleepToHealthConnect: Boolean,
    val zone: ZoneId,
)

/**
 * The notices of one night, TAGGED with that night's key: a result for another night is never shown
 * under this one. [recency] sits above the stage details; [rows] are the caveats below the card and
 * never more than two.
 */
data class SleepNoticeResult(val nightKey: Instant, val recency: SleepNotice?, val rows: List<SleepNotice>)

/** Builds the coverage a night's confidence is judged on. */
object SleepCoverage {
    /**
     * [edges] are the store's three single-row reads joined with the epoch archive; [postWake] are the
     * readings the store holds in the minutes after waking (one bounded range read). The run after
     * the edge is walked over both, so a night too old for any archive gets the trailing-edge verdict
     * the store alone can give.
     */
    fun of(edges: ExportCoverageWitness.Edges, postWake: List<Instant>): SleepConfidence.Coverage {
        val after = (edges.measurementsAfterEnd + postWake).filter { it.isAfter(edges.inBedEnd) }.distinct().sorted()
        return SleepConfidence.Coverage(
            inBedStart = edges.inBedStart,
            inBedEnd = edges.inBedEnd,
            lastMeasurementBeforeStart = edges.lastMeasurementBeforeStart,
            firstMeasurementAfterEnd = listOfNotNull(edges.firstMeasurementAfterEnd, after.firstOrNull()).minOrNull(),
            measurementsAfterEnd = after,
            earliestRetainedMeasurement = edges.earliestRetainedMeasurement,
        )
    }
}

/**
 * The notices of the Sleep card, pure: the clock, the zone and every read are inputs.
 *
 * Which rows show together is decided here and only here, at most two: the capture hint is never
 * displaced; the edited notice displaces the coverage caveats (they would ask the wearer to edit
 * what they already edited); the capture hint and the front-edge caveat never stand together (the
 * same edge told twice), nor does the duration note stand beside the capture hint (a short capture
 * is under-counted, the opposite of a high reading); the duration note needs a contiguous night.
 */
object SleepNotices {

    fun compute(input: SleepNoticeInput): SleepNoticeResult =
        SleepNoticeResult(nightKey = input.night.night, recency = recency(input), rows = rows(input))

    private fun clock(zone: ZoneId): (Instant) -> String {
        val format = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)
        return { format.format(it) }
    }

    private fun usable(n: SleepNightInput): Boolean = n.inBedStart.isAfter(SleepEdit.DISTANT_PAST) && n.inBedEnd.isAfter(n.inBedStart)

    private fun recency(i: SleepNoticeInput): SleepNotice? {
        if (!i.isNewest) return null
        if (i.nightsWaiting > 0) return SleepNotice(NoticeKind.UNSAVED, unsaved(i.nightsWaiting))
        val n = i.night
        val status = MissedNight.status(
            now = i.now,
            bedMinutes = i.schedule.bedMinutes,
            wakeMinutes = i.schedule.wakeMinutes,
            nightWake = n.wake,
            wakeKnown = n.wake.isAfter(SleepEdit.DISTANT_PAST),
            lastSyncAt = i.lastSyncAt,
            zone = i.zone,
        )
        return when (status) {
            MissedNight.Status.OK -> null
            MissedNight.Status.NOT_SYNCED_YET -> SleepNotice(NoticeKind.NOT_SYNCED, NOT_SYNCED)
            MissedNight.Status.MISSING -> SleepNotice(NoticeKind.MISSED, MISSED)
        }
    }

    private fun unsaved(count: Int): String {
        val subject = if (count == 1) "1 night hasn't" else "$count nights haven't"
        val pronoun = if (count == 1) "it isn't" else "they aren't"
        val stays = if (count == 1) "It stays" else "They stay"
        return "$subject been saved yet, so $pronoun in Health Connect or here. $stays on the phone, and a later sync saves ${if (count == 1) "it" else "them"}."
    }

    private fun rows(i: SleepNoticeInput): List<SleepNotice> {
        val n = i.night
        val format = clock(i.zone)
        val truncated = truncated(i)
        val rows = mutableListOf<SleepNotice>()
        if (truncated) rows += SleepNotice(NoticeKind.CAPTURE, "Synced only from ${format(n.inBedStart)} — the rest of the night didn't transfer off the ring. Make sure the official RingConn app isn't connected (only one app can pull the ring), then open OpenCircuit in the morning to sync the full night.")
        val edited = if (n.isEdited && n.assertedTagged) EditedNightNotice.line(n.measuredAsleepSeconds, n.assertedAsleepSeconds, i.writesSleepToHealthConnect) else null
        if (edited != null) {
            rows += SleepNotice(NoticeKind.EDITED, edited)
            return rows
        }
        val coverage = i.coverage ?: return rows
        val asleep = n.asleepMin * 60.0
        val assessment = SleepConfidence.assess(asleep, n.measuredInBedSeconds, coverage)
        val contiguous = !usable(n) || SleepWindowCaption.isContiguous(Duration.between(n.inBedStart, n.inBedEnd).seconds.toDouble(), n.measuredInBedSeconds)
        for (hint in SleepConfidence.hints(assessment, format)) {
            when (hint.reason) {
                is SleepConfidence.Reason.NoRecordingAfterWake -> rows += SleepNotice(NoticeKind.BACK_EDGE, hint.text)
                is SleepConfidence.Reason.NoRecordingBeforeBedtime -> if (!truncated) rows += SleepNotice(NoticeKind.FRONT_EDGE, hint.text)
                SleepConfidence.Reason.DurationLikelyHigh -> if (contiguous && !truncated) rows += SleepNotice(NoticeKind.DURATION, hint.text)
            }
        }
        return rows
    }

    /** The captured night starts long after the scheduled bedtime and fits the ring's buffer: the front was likely lost. Needs the schedule on. */
    private fun truncated(i: SleepNoticeInput): Boolean {
        val n = i.night
        if (!i.schedule.enabled || !usable(n)) return false
        val bedtime = SleepWindow.interval(i.schedule.bedMinutes, i.schedule.wakeMinutes, n.inBedEnd, i.zone)?.start
        val captured = Duration.ofSeconds(n.measuredInBedSeconds.toLong())
        return SleepCaptureCoverage.classify(n.inBedStart, captured, bedtime) == SleepCaptureCoverage.Coverage.LIKELY_TRUNCATED
    }

    private const val NOT_SYNCED = "Not synced yet. Last night is not on your phone yet. Open the Ring tab and tap Sync now; the night appears when the ring has sent it. Your most recent night shows until then."
    private const val MISSED = "No sleep recorded for last night. Your most recent recorded night shows instead; wear your ring to bed and sync in the morning."
}
