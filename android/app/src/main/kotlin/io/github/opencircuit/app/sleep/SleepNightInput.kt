package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepSegment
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
) {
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
        )
    }
}
