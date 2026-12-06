package io.github.opencircuit.app.today

import io.github.opencircuit.app.live.BeatScale

/**
 * The hero's beating heart as pure rules, so the screen only draws what they say. The heart is there
 * only while heart rate is live ([shown]); it beats to the live number ([bpm]) and is still when
 * there is no such number or the phone asks for reduced motion ([scale]).
 */
object HeroHeart {

    /** The heart is drawn: a heart-rate measure runs. Not live, no heart. */
    fun shown(state: TodayUiState): Boolean = state.heartRateLive

    /**
     * The bpm the heart beats to: the live number while it is a fresh one. Null when the reading is not
     * live, has no number, is not a positive whole number, is still warming up on an older value, or
     * has lost the signal (the number then is the last one, not a pulse).
     */
    fun bpm(state: TodayUiState): Int? {
        if (!state.heartRateLive || state.heartRate.status != null) return null
        return state.heartRate.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * The heart's size at [seconds] on a fixed clock: [BeatScale] when it beats ([bpm] known and
     * [animate] on), the resting size otherwise.
     */
    fun scale(bpm: Int?, animate: Boolean, seconds: Double): Double {
        if (bpm == null || !animate) return REST
        return BeatScale.scale(bpm, BeatScale.phase(seconds, bpm))
    }

    private const val REST = 1.0
}
