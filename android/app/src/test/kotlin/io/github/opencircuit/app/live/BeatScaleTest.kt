package io.github.opencircuit.app.live

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The beating heart's size as a pure rule (upstream's `BeatingHeart` in `LiveVitalReadout.swift`
 * @ 2d07e550, re-implemented from its rule, not ported): a quick "lub" in the first fifth of each
 * beat, the heart growing by 0.14 at the peak, then rest. One beat lasts `60 / bpm` seconds with the
 * bpm held to 30..220. Whether the heart is still (not live, reduced motion) is the caller's; with no
 * bpm the function itself says "rest". Every number below is typed, not read from the constants.
 */
class BeatScaleTest {

    private fun close(expected: Double, actual: Double, what: String) = assertEquals(expected, actual, 1e-9, what)

    @Test
    fun theHeartIsAtRestAtTheStartOfABeat() = close(1.0, BeatScale.scale(60, 0.0), "sin(0) = 0")

    @Test
    fun theHeartPeaksAtOneFortyOneAtAHundredthOfTheBeat() = close(1.14, BeatScale.scale(60, 0.1), "sin(pi/2) = 1, so 1 + 0.14")

    @Test
    fun aQuarterOfTheLubIsTheSineOfAQuarterTurn() = close(1.0 + 0.14 * Math.sin(Math.PI / 4), BeatScale.scale(72, 0.05), "phase 0.05 is a quarter of the first fifth")

    @Test
    fun theHeartRestsFromTheFifthOfTheBeatOn() {
        close(1.0, BeatScale.scale(60, 0.2), "the lub ends exactly at a fifth")
        close(1.0, BeatScale.scale(60, 0.5), "mid-beat")
        close(1.0, BeatScale.scale(60, 0.999), "end of the beat")
    }

    @Test
    fun noBpmMeansRestWhateverThePhase() {
        close(1.0, BeatScale.scale(null, 0.1), "no reading yet")
    }

    @Test
    fun theBeatPeriodIsSixtyOverTheBpmHeldToThirtyThroughTwoTwenty() {
        close(1.0, BeatScale.periodSeconds(60), "60 bpm")
        close(0.5, BeatScale.periodSeconds(120), "120 bpm")
        close(2.0, BeatScale.periodSeconds(10), "below 30 is held to 30")
        close(2.0, BeatScale.periodSeconds(30), "30 is allowed")
        close(60.0 / 220, BeatScale.periodSeconds(500), "above 220 is held to 220")
        close(60.0 / 220, BeatScale.periodSeconds(220), "220 is allowed")
    }

    @Test
    fun theBeatPhaseIsHowFarThroughTheCurrentBeatTheClockIs() {
        close(0.25, BeatScale.phase(10.25, 60), "a quarter into the 11th one-second beat")
        close(0.0, BeatScale.phase(10.0, 60), "on a beat")
        close(0.5, BeatScale.phase(3.25, 120), "0.25 s into a 0.5 s beat")
    }
}
