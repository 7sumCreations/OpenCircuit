package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SkinTempBaseline
import io.github.opencircuit.ringkit.SleepConfidence
import java.time.Instant
import java.time.LocalDate

/**
 * What the Sleep tab reads beside the night itself, loaded together with it: the overnight means
 * over the in-bed window, the skin-temperature report, the day's naps, the coverage the notices are
 * judged on and the night strip's window.
 */
data class SleepDetail(
    val overnight: Overnight = Overnight(),
    val skin: SkinInput = SkinInput(),
    val naps: List<NapInput> = emptyList(),
    /** The night's recording edges for the notices; null when they could not be read. */
    val coverage: SleepConfidence.Coverage? = null,
    val strip: SleepStripData = SleepStripData(),
)

/** Each metric's mean over the night's in-bed window; null when the window holds no reading of it. SpO₂ is stored as 0–1. */
data class Overnight(
    val heartRate: Double? = null,
    val hrv: Double? = null,
    val spo2: Double? = null,
    val respiratory: Double? = null,
)

/**
 * The night's skin temperature against the wearer's usual. [nightlyC] is null when the night has
 * none; [baselineC] and [offsetC] are null until three earlier nights exist. [offsets] are the last
 * two weeks' nights against that same usual, for the chart, in time order; [anyNightHasTemp] says
 * whether any night in the loaded window has one.
 */
data class SkinInput(
    val nightlyC: Double? = null,
    val baselineC: Double? = null,
    val offsetC: Double? = null,
    val band: SkinTempBaseline.DeviationBand? = null,
    val offsets: List<SkinOffset> = emptyList(),
    val anyNightHasTemp: Boolean = false,
)

data class SkinOffset(val night: Instant, val offsetC: Double)

/**
 * One nap as the tab lists it: the window it shows, whether the wearer added or edited it, and the
 * [key] the store knows it by (the start it was detected at, which an edit does not move).
 */
data class NapInput(val start: Instant, val end: Instant, val asleepMin: Int, val manuallyAdded: Boolean, val edited: Boolean, val key: Instant = start)

/** One stored night in the strip: its key and the minutes asleep. */
data class StripNight(val night: Instant, val asleepMin: Int)

/**
 * The night strip's window: the stored nights from [from] to [to] (wake days, inclusive), and the
 * nearest stored night before and after the one shown, which can lie outside the window. [hasEarlier]
 * says a night is stored before [from], so the strip can be asked to reach back further.
 */
data class SleepStripData(
    val nights: List<StripNight> = emptyList(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val previous: Instant? = null,
    val next: Instant? = null,
    val hasEarlier: Boolean = false,
)
