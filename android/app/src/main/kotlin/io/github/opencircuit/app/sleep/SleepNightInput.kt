package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.store.SleepBasis
import io.github.opencircuit.store.StoredNight
import java.time.Instant

/**
 * The part of one stored night the Sleep tab reads, as the app owns it: the store builds its night
 * type only itself, so the presenters take this plain value and a test can build any night shape.
 *
 * [night] is the store's key (the start of the wake day). Every time is the one the night SHOWS:
 * the edited bedtime, onset and wake once the wearer edited it, the recorded ones before.
 */
data class SleepNightInput(
    val night: Instant,
    val inBedStart: Instant,
    val inBedEnd: Instant,
    val onset: Instant,
    val wake: Instant,
    val asleepMin: Int,
    val deepMin: Int,
    val lightMin: Int,
    val remMin: Int,
    val awakeMin: Int,
    val efficiency: Double,
    /** 0 means not computed. */
    val sleepScore: Int,
    val stressScore: Int,
    /** The wearer's 1–9 rating; 0 means none. */
    val feelScore: Int,
    /** The night's current timeline, as stored; empty when none was recorded. */
    val hypnogram: List<SleepSegment>,
    val isEdited: Boolean,
    /** Average heart rate per stage in bpm; a stage with no value is 0. */
    val hrDeep: Int = 0,
    val hrLight: Int = 0,
    val hrRem: Int = 0,
    val hrAwake: Int = 0,
    /** One level per epoch: 0 still, 1 light, 2 active; empty when none was stored. */
    val movementLevels: List<Int> = emptyList(),
    /** The night's mean skin temperature in °C; 0 means none. */
    val skinTempC: Double = 0.0,
    /** The overnight sleep-apnea estimate; null when the night has no valid window (the row is then hidden). */
    val osa: OsaInput? = null,
    /** The gap-excluded in-bed total in seconds (what the staged night measured); 0 when unknown. */
    val measuredInBedSeconds: Double = 0.0,
    /** Seconds of asleep time the ring measured and the wearer asserted; negative when not computed. */
    val measuredAsleepSeconds: Double = -1.0,
    val assertedAsleepSeconds: Double = -1.0,
    /** The night carries the wearer's own account beside the measurement (the basis the edited notice needs). */
    val assertedTagged: Boolean = false,
) {
    /** The sleep-apnea figures of one night. */
    data class OsaInput(val validWindows: Int, val avgSpO2: Double, val minSpO2: Double, val timeBelow90Seconds: Double, val odi: Double)

    companion object {
        /** The values the night shows, from the store's own night. */
        fun of(stored: StoredNight): SleepNightInput = SleepNightInput(
            night = stored.night,
            inBedStart = stored.currentInBedStart,
            inBedEnd = stored.currentInBedEnd,
            onset = stored.currentOnset,
            wake = stored.currentWake,
            asleepMin = stored.asleepMin,
            deepMin = stored.deepMin,
            lightMin = stored.lightMin,
            remMin = stored.remMin,
            awakeMin = stored.awakeMin,
            efficiency = stored.efficiency,
            sleepScore = stored.sleepScore,
            stressScore = stored.stressScore,
            feelScore = stored.feelScore,
            hypnogram = stored.hypnogram,
            isEdited = stored.isManuallyEdited,
            hrDeep = stored.hrDeep,
            hrLight = stored.hrLight,
            hrRem = stored.hrRem,
            hrAwake = stored.hrAwake,
            movementLevels = stored.movementLevels,
            skinTempC = stored.skinTempC,
            osa = stored.osaValidWindows.takeIf { it > 0 }?.let {
                OsaInput(it, stored.osaAvgSpO2, stored.osaMinSpO2, stored.osaTimeBelow90Sec, stored.osaODI)
            },
            measuredInBedSeconds = stored.asSummary.inBed.toMillis() / 1000.0,
            measuredAsleepSeconds = stored.measuredAsleepSeconds,
            assertedAsleepSeconds = stored.assertedAsleepSeconds,
            assertedTagged = stored.sleepBasis == SleepBasis.ASSERTED_TAGGED,
        )
    }
}
