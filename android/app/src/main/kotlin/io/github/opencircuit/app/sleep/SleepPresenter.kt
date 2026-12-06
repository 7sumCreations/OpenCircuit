package io.github.opencircuit.app.sleep

import io.github.opencircuit.app.today.TileNumber
import io.github.opencircuit.app.today.TodayDashboard
import io.github.opencircuit.app.ui.charts.HypnogramGeometry
import io.github.opencircuit.ringkit.SkinTempBaseline
import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepProvenance
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStress
import io.github.opencircuit.ringkit.SleepWindowCaption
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
    /** The night browser: the strip, previous and next; null with no night stored at all. */
    val strip: SleepStripUi? = null,
    /** The sheet open over the screen, or null. */
    val sheet: SleepSheetUi? = null,
    /** The sleep trend cards; null until the store has any night. */
    val trends: SleepTrendsUi? = null,
)

/**
 * The night browser: one day per cell from the window's start to its end, a stored night with its
 * hours asleep or a dashed stub (no data, still tappable), the neighbouring stored nights, and
 * whether a night is stored before the window. [selected] is the wake day shown.
 */
data class SleepStripUi(
    val days: List<StripDayUi>,
    val selected: LocalDate,
    val previous: LocalDate?,
    val next: LocalDate?,
    val hasEarlier: Boolean,
    /** The newest stored night's wake day, so "latest" can be offered. */
    val newest: LocalDate?,
)

/** One strip cell: [asleepMin] null is a stub with no data. [fraction] is its bar height (a 10 h night is full). */
data class StripDayUi(val day: LocalDate, val label: String, val asleepMin: Int?, val fraction: Float, val selected: Boolean, val description: String)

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
    /** The stage bar: deep, light, REM, awake, each with its time and share; empty when no stage minutes are stored. */
    val stageBar: List<StageShare> = emptyList(),
    /** "Asleep 23:04–05:39 · 19m to fall asleep", or null with no real asleep window. */
    val caption: String? = null,
    val overnight: OvernightUi = OvernightUi(),
    val stageHr: StageHrUi = StageHrUi(),
    val stress: StressUi = StressUi(),
    /** The sleep-apnea card; null (hidden entirely) when the night has no valid window. */
    val osa: OsaUi? = null,
    val skin: SkinUi = SkinUi(),
    val movement: MovementUi = MovementUi(),
    val naps: NapsUi = NapsUi(),
    /** "88% efficiency · est." */
    val efficiency: String = "",
    /** The note above the stage details (unsaved, missed, not synced); null for none or for another night's. */
    val recency: SleepNotice? = null,
    /** The caveats under the card, at most two. */
    val notices: List<SleepNotice> = emptyList(),
    /** The wearer's own 1-9 rating of the night; 0 when not rated. */
    val rating: Int = 0,
)

/** One stage's share of the night: [text] is "1 h 32 m"; [fraction] its part of the staged time. */
data class StageShare(val stage: String, val minutes: Int, val text: String, val fraction: Float)

/** One labelled figure: "HR" "54" "bpm". */
data class Stat(val label: String, val value: String, val unit: String)

/** The overnight averages over the in-bed window; each metric with no reading is left out, and [empty] says so when all are. */
data class OvernightUi(val stats: List<Stat> = emptyList(), val empty: String? = null)

/** Average heart rate per stage, "Deep" to "49 bpm"; [empty] when none was stored. */
data class StageHrUi(val rows: List<Pair<String, String>> = emptyList(), val empty: String? = null)

/** The overnight stress estimate: the score, its band word and the four bands with the active one. */
data class StressUi(
    val score: Int? = null,
    val band: String? = null,
    val bands: List<String> = emptyList(),
    val activeBand: Int = -1,
    val empty: String? = null,
)

/** The sleep-apnea estimate, shown only when the night has valid windows. */
data class OsaUi(val tag: String, val stats: List<Stat>, val caption: String)

/**
 * Skin temperature against the usual: [value] "35.4 °C", [versus] "+0.3 °C vs usual", [sentence] in
 * words, [offsets] the last two weeks' nights against the usual (bars), [empty] when the night has none.
 */
data class SkinUi(
    val value: String? = null,
    val versus: String? = null,
    val sentence: String? = null,
    val offsets: List<SkinBar> = emptyList(),
    val empty: String? = null,
)

data class SkinBar(val label: String, val offsetC: Double)

/** Movement through the night: the epoch levels (0 still, 1 light, 2 active) and a sentence about them. */
data class MovementUi(val levels: List<Int> = emptyList(), val summary: String? = null, val empty: String? = null)

/** The day's naps: a heading, one line each, or the words for none. */
data class NapsUi(
    val heading: String = "Naps",
    val rows: List<String> = emptyList(),
    val empty: String? = null,
    /** The store's key of each row's nap, in row order: what a tap on the row edits. */
    val keys: List<Instant> = emptyList(),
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
    /** The notices last computed; shown only under the night they are tagged with. */
    val notices: SleepNoticeResult? = null,
)

/** The Sleep tab's words and shapes, pure: the clock and the zone are inputs. */
object SleepPresenter {

    fun present(input: SleepInput): SleepUiState {
        val stored = input.stored ?: return SleepUiState(loading = true)
        val night = stored.night
        val strip = strip(stored, input.zone)
        if (night != null) return SleepUiState(loading = false, night = night(night, stored.detail, input), strip = strip)
        return SleepUiState(loading = false, empty = empty(stored, input), strip = strip)
    }

    // The night browser

    private fun strip(stored: SleepStored, zone: ZoneId): SleepStripUi? {
        val data = stored.detail?.strip ?: return null
        val from = data.from ?: return null
        val to = data.to ?: return null
        val selected = stored.day ?: stored.night?.let { LocalDate.ofInstant(it.night, zone) } ?: to
        val byDay = data.nights.associateBy { LocalDate.ofInstant(it.night, zone) }
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { day ->
            val minutes = byDay[day]?.asleepMin?.takeIf { it > 0 }
            val spoken = STRIP_SPOKEN.format(day)
            StripDayUi(
                day = day,
                label = STRIP_LABEL.format(day),
                asleepMin = minutes,
                fraction = if (minutes == null) 0f else (minutes / FULL_BAR_MINUTES).coerceAtMost(1f),
                selected = day == selected,
                description = if (minutes == null) "$spoken, no sleep stored" else "$spoken, ${TileNumber.DURATION.format(minutes.toDouble())} asleep",
            )
        }.toList()
        return SleepStripUi(
            days = days,
            selected = selected,
            previous = data.previous?.let { LocalDate.ofInstant(it, zone) },
            next = data.next?.let { LocalDate.ofInstant(it, zone) },
            hasEarlier = data.hasEarlier,
            newest = stored.newestNight?.let { LocalDate.ofInstant(it, zone) },
        )
    }

    private const val FULL_BAR_MINUTES = 600f
    private val STRIP_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d", Locale.ENGLISH)
    private val STRIP_SPOKEN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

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

    private fun night(n: SleepNightInput, detail: SleepDetail?, input: SleepInput): SleepNightUi {
        val now = input.now
        val zone = input.zone
        val notices = input.notices?.takeIf { it.nightKey == n.night }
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
        // A block the wearer entered is drawn faded; the list says so in words too, so it is not opacity alone.
        val rows = plotted.map {
            val entered = if (it.provenance != SleepProvenance.MEASURED) " · entered by you" else ""
            "${HypnogramGeometry.row(it.stage)!!.label} · ${HypnogramGeometry.span(it, zone)}$entered"
        }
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
            stageBar = stageBar(n),
            caption = caption(n, clock),
            overnight = overnight(detail?.overnight),
            stageHr = stageHr(n),
            stress = stress(n),
            osa = n.osa?.takeIf { it.validWindows > 0 }?.let(::osa),
            skin = skin(n, detail?.skin, zone),
            movement = movement(n.movementLevels),
            naps = naps(detail?.naps.orEmpty(), clock),
            efficiency = "${TileNumber.WHOLE.format(n.efficiency * 100)}% efficiency · est.",
            recency = notices?.recency,
            notices = notices?.rows.orEmpty(),
            rating = n.feelScore.coerceIn(0, RatingDots.COUNT),
        )
    }

    // The card's rows

    private fun stageBar(n: SleepNightInput): List<StageShare> {
        val parts = listOf("Deep" to n.deepMin, "Light" to n.lightMin, "REM" to n.remMin, "Awake" to n.awakeMin)
        val total = parts.sumOf { it.second }
        if (total <= 0) return emptyList()
        return parts.map { (stage, minutes) -> StageShare(stage, minutes, TileNumber.DURATION.format(minutes.toDouble()), minutes.toFloat() / total) }
    }

    private fun caption(n: SleepNightInput, clock: DateTimeFormatter): String? {
        if (!n.onset.isAfter(SleepEdit.DISTANT_PAST)) return null
        val inBedStart = n.inBedStart.takeIf { it.isAfter(SleepEdit.DISTANT_PAST) }
        return SleepWindowCaption.line(n.onset, n.wake, inBedStart, n.measuredInBedSeconds) { clock.format(it) }
    }

    private fun overnight(o: Overnight?): OvernightUi {
        val stats = buildList {
            o?.heartRate?.let { add(Stat("HR", TileNumber.WHOLE.format(it), "bpm")) }
            o?.hrv?.let { add(Stat("HRV", TileNumber.WHOLE.format(it), "ms")) }
            o?.spo2?.let { add(Stat("SpO₂", TileNumber.WHOLE.format(it * 100), "%")) }
            o?.respiratory?.let { add(Stat("Breathing", TileNumber.ONE_DECIMAL.format(it), "breaths / min")) }
        }
        return OvernightUi(stats, if (stats.isEmpty()) "No heart rate, HRV, blood oxygen or breathing readings were recorded overnight." else null)
    }

    private fun stageHr(n: SleepNightInput): StageHrUi {
        val rows = listOf("Deep" to n.hrDeep, "Light" to n.hrLight, "REM" to n.hrRem, "Awake" to n.hrAwake)
            .filter { it.second > 0 }.map { it.first to "${it.second} bpm" }
        return StageHrUi(rows, if (rows.isEmpty()) "No stage heart rates were stored for this night." else null)
    }

    private fun stress(n: SleepNightInput): StressUi {
        if (n.stressScore <= 0) return StressUi(empty = "No stress estimate for this night.")
        val band = SleepStress.Band.of(n.stressScore)
        return StressUi(n.stressScore, band.label, SleepStress.Band.entries.map { it.label }, band.ordinal)
    }

    private fun osa(o: SleepNightInput.OsaInput): OsaUi = OsaUi(
        tag = "Experimental",
        stats = listOf(
            Stat("Avg", TileNumber.WHOLE.format(o.avgSpO2), "%"),
            Stat("Min", TileNumber.WHOLE.format(o.minSpO2), "%"),
            Stat("Below 90%", TileNumber.WHOLE.format(o.timeBelow90Seconds / 60), "min"),
            Stat("ODI", TileNumber.ONE_DECIMAL.format(o.odi), "/ h"),
        ),
        caption = "Estimate from the ring's overnight PPG, not a medical diagnosis. See a clinician for a sleep-apnea evaluation.",
    )

    private fun skin(n: SleepNightInput, s: SkinInput?, zone: ZoneId): SkinUi {
        val tonight = s?.nightlyC ?: n.skinTempC.takeIf { it > 0 }
        if (tonight == null) {
            return SkinUi(empty = "No skin temperature for this night. It is only recorded while the ring stays connected, and there were not enough readings to compare.")
        }
        val offset = s?.offsetC
        val sentence = when {
            offset == null -> "Your usual appears after three earlier nights with a temperature."
            s.band == SkinTempBaseline.DeviationBand.ABNORMAL_RISE -> "Warmer than your usual."
            s.band == SkinTempBaseline.DeviationBand.ABNORMAL_DROP -> "Cooler than your usual."
            else -> "Within your usual range."
        }
        return SkinUi(
            value = "${TileNumber.ONE_DECIMAL.format(tonight)} °C",
            versus = offset?.let { "${TileNumber.ONE_DECIMAL.formatDelta(it)} °C vs usual" },
            sentence = sentence,
            offsets = s?.offsets.orEmpty().map { SkinBar(STRIP_LABEL.format(LocalDate.ofInstant(it.night, zone)), it.offsetC) },
        )
    }

    private fun movement(levels: List<Int>): MovementUi {
        if (levels.isEmpty()) return MovementUi(empty = "No movement was recorded for this night.")
        val still = levels.count { it == 0 }
        var spells = 0
        var previous = 0
        for (level in levels) {
            if (level == 2 && previous != 2) spells++
            previous = level
        }
        val spellWords = when (spells) {
            0 -> "no restless spells"
            1 -> "1 restless spell"
            else -> "$spells restless spells"
        }
        val percent = TileNumber.WHOLE.format(still * 100.0 / levels.size)
        return MovementUi(levels, "Still for $percent% of the night, with $spellWords.")
    }

    private fun naps(naps: List<NapInput>, clock: DateTimeFormatter): NapsUi {
        if (naps.isEmpty()) return NapsUi(empty = "No naps this day.")
        val total = TileNumber.DURATION.format(naps.sumOf { it.asleepMin }.toDouble())
        val heading = "${naps.size} ${if (naps.size == 1) "nap" else "naps"} · $total asleep"
        val rows = naps.map {
            val tag = when {
                it.manuallyAdded -> " · Added"
                it.edited -> " · Edited"
                else -> ""
            }
            "${clock.format(it.start)}–${clock.format(it.end)} · ${TileNumber.DURATION.format(it.asleepMin.toDouble())}$tag"
        }
        return NapsUi(heading, rows, keys = naps.map { it.key })
    }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)
}
