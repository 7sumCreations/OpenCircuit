package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.today.TileNumber
import io.github.opencircuit.app.today.TodayDashboard
import io.github.opencircuit.app.ui.charts.HypnogramGeometry
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.WellnessBalance
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The Sleep tab's state: loading before the first load only, then a night or the words for why there is none. */
data class SleepUiState(
    /** True only before the first load finishes; never again after it. */
    val loading: Boolean = true,
    val night: SleepNightUi? = null,
    val empty: SleepEmptyUi? = null,
)

/** The night as the screen draws it: the headline, the hypnogram and its stage list. */
data class SleepNightUi(
    /** The store's key for the night. */
    val key: Instant,
    /** The wake day the night is keyed on. */
    val day: LocalDate,
    /** "Sat, Dec 5 → Sun, Dec 6": the in-bed dates (one date when both ends fall on it). */
    val title: String,
    /** "Last night" for the night keyed today; null otherwise. */
    val subtitle: String?,
    /** "6 h 13 m". */
    val asleep: String,
    /** "7 h 02 m in bed"; null when the night has no usable in-bed window. */
    val inBed: String?,
    /** The in-bed range "22:45 → 05:47"; null when the night has no usable in-bed window. */
    val window: String?,
    /** The sleep score; null when not computed. */
    val score: Int?,
    val tier: WellnessBalance.Tier?,
    /** "Good", "Excellent" or "Needs improvement"; null with no score. */
    val tierWord: String?,
    /** A shape per tier so colour is never the only cue. */
    val glyph: String?,
    /** The wearer edited this night. */
    val edited: Boolean,
    /** The stored timeline's drawable blocks, in time order; empty when none was recorded. */
    val hypnogram: List<SleepSegment>,
    val hasTimeline: Boolean,
    /** One line per block: "Light · 23:04 – 01:00 · 1h 56m", for a screen reader and the list under the chart. */
    val stageRows: List<String>,
    /** The zone the times are read in, for the chart's tap readout. */
    val zone: ZoneId,
    /** What a screen reader says for the headline. */
    val description: String,
)

/** Why there is no night to show, and whether the newest night is on offer instead. */
data class SleepEmptyUi(val title: String, val body: String, val showLatest: Boolean = false)

/** What the presenter reads: the load (null before the first), the last sync, the clock and the zone. */
data class SleepInput(
    val stored: SleepStored?,
    /** The last logged sync's end; null with none. */
    val lastSyncAt: Instant?,
    /** The sync log has been read: before it has, an empty log proves nothing. */
    val syncKnown: Boolean,
    val now: Instant,
    val zone: ZoneId,
)

/** The Sleep tab's words and shapes, pure: the clock and the zone are inputs. */
object SleepPresenter {

    fun present(input: SleepInput): SleepUiState {
        val stored = input.stored ?: return SleepUiState(loading = true)
        val night = stored.night
        if (night != null) return SleepUiState(loading = false, night = night(night, input.now, input.zone))
        return SleepUiState(loading = false, empty = empty(stored, input))
    }

    private fun empty(stored: SleepStored, input: SleepInput): SleepEmptyUi {
        val day = stored.day
        if (stored.newestNight != null && day != null) {
            return SleepEmptyUi("No sleep stored for ${DAY.format(day)}", "The ring has no night on file for that date. Pick another night, or go back to the latest.", showLatest = true)
        }
        if (input.syncKnown && input.lastSyncAt == null) {
            return SleepEmptyUi("No sleep yet", "Connect your ring on the Ring tab and sync once. Wear it to bed and your night appears here the next morning.")
        }
        return SleepEmptyUi("No night stored yet", "The ring has synced, but no night has been staged yet. Wear it to bed and sync in the morning.")
    }

    private fun night(n: SleepNightInput, now: Instant, zone: ZoneId): SleepNightUi {
        val wakeDay = LocalDate.ofInstant(n.night, zone)
        val usable = n.inBedStart.isAfter(SleepEdit.DISTANT_PAST) && n.inBedEnd.isAfter(n.inBedStart)
        val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)
        val window = if (usable) "${clock.format(n.inBedStart)} → ${clock.format(n.inBedEnd)}" else null
        val inBedMinutes = if (usable) Duration.between(n.inBedStart, n.inBedEnd).toMinutes() else null
        val title = if (usable) {
            val from = LocalDate.ofInstant(n.inBedStart, zone)
            val to = LocalDate.ofInstant(n.inBedEnd, zone)
            if (from == to) DAY.format(from) else "${DAY.format(from)} → ${DAY.format(to)}"
        } else {
            "Night to ${DAY.format(wakeDay)}"
        }
        val score = n.sleepScore.takeIf { it > 0 }
        val tier = score?.let(WellnessBalance.Tier::of)
        val tierWord = tier?.let(TodayDashboard::tierWord)
        val plotted = HypnogramGeometry.plotted(n.hypnogram)
        val rows = plotted.map { "${HypnogramGeometry.row(it.stage)!!.label} · ${HypnogramGeometry.span(it, zone)}" }
        val asleep = TileNumber.DURATION.format(n.asleepMin.toDouble())
        val inBed = inBedMinutes?.let { "${TileNumber.DURATION.format(it.toDouble())} in bed" }
        val description = buildString {
            append("Slept $asleep")
            inBed?.let { append(", $it") }
            window?.let { append(", from ${it.replace(" → ", " to ")}") }
            if (score != null && tierWord != null) append(". Sleep score $score out of 100, $tierWord")
            if (n.isEdited) append(". Edited")
        }
        return SleepNightUi(
            key = n.night,
            day = wakeDay,
            title = title,
            subtitle = if (wakeDay == LocalDate.ofInstant(now, zone)) "Last night" else null,
            asleep = asleep,
            inBed = inBed,
            window = window,
            score = score,
            tier = tier,
            tierWord = tierWord,
            glyph = tier?.let(TodayDashboard::glyph),
            edited = n.isEdited,
            hypnogram = plotted,
            hasTimeline = plotted.isNotEmpty(),
            stageRows = rows,
            zone = zone,
            description = description,
        )
    }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)
}
