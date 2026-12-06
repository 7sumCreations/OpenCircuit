package io.github.opencircuit.app.live

/**
 * The size of the beating heart on the live readout, as a pure rule of the clock and the bpm.
 *
 * The rule is upstream's `BeatingHeart` (`ios/OpenCircuit/Dashboard/LiveVitalReadout.swift` @ 2d07e550,
 * re-implemented from the rule, not ported): one beat lasts `60 / bpm` seconds, with the bpm held to
 * 30..220; in the first fifth of the beat the heart grows by up to 0.14 along a half sine (a quick
 * "lub"), then rests at its normal size until the next beat. Whether the heart stays still (not live,
 * reduced motion on) is the caller's; with no bpm this returns the resting size by itself. The time is
 * passed in, never read here, so a test or a reduced-motion switch can drive it.
 *
 * Kotlin-only: a phase that is not a number rests, a phase outside one beat wraps into it, and a clock
 * before the epoch still gives a phase inside one beat (Swift's `truncatingRemainder` would give a
 * negative one).
 */
object BeatScale {

    /** The share of a beat the "lub" takes. */
    private const val LUB_FRACTION = 0.2

    /** How much larger the heart is at the peak of the "lub". */
    private const val PEAK_GROWTH = 0.14

    private const val MIN_BPM = 30
    private const val MAX_BPM = 220

    /** The length of one beat in seconds, the bpm held to 30..220. */
    fun periodSeconds(bpm: Int): Double = 60.0 / bpm.coerceIn(MIN_BPM, MAX_BPM)

    /**
     * How far through the current beat the clock is, 0 up to but not including 1, for a clock of
     * [seconds] (any fixed origin) at [bpm]. A clock that is not a number reads as the start of a beat.
     */
    fun phase(seconds: Double, bpm: Int): Double {
        if (!seconds.isFinite()) return 0.0
        val period = periodSeconds(bpm)
        val within = seconds - Math.floor(seconds / period) * period
        return (within / period).coerceIn(0.0, Math.nextDown(1.0))
    }

    /**
     * The heart's scale, 1 at rest up to 1.14 at the peak of the "lub", at [phase] of a beat. Null [bpm]
     * rests. A phase that is not a number rests; one outside 0..1 wraps into it.
     */
    fun scale(bpm: Int?, phase: Double): Double {
        if (bpm == null || !phase.isFinite()) return 1.0
        val p = phase - Math.floor(phase)
        return if (p < LUB_FRACTION) 1.0 + PEAK_GROWTH * Math.sin(p / LUB_FRACTION * Math.PI) else 1.0
    }
}
