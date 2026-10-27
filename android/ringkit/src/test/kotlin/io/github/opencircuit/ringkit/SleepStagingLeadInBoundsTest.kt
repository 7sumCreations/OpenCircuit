package io.github.opencircuit.ringkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The evening lead-in trim, called directly: where it starts, where it stops, and that it only ever
 * adds awake. Arrays are raw (no production builder); every bpm is invented. Defaults: a run of 6
 * epochs sustains, a lead-in under 16 epochs is not judged.
 */
class SleepStagingLeadInBoundsTest {

    private val tuning = SleepStaging.Tuning()

    private val high = 80.0
    private val low = 60.0

    /** The sleep program (strict sleep vitals) runs from [programStart]; HR is [high] where [highAt] says so, [low] elsewhere. */
    private fun night(n: Int, programStart: Int, highAt: (Int) -> Boolean): Triple<BooleanArray, List<Double>, List<Boolean>> {
        val hr = List(n) { if (highAt(it)) high else low }
        val vitals = List(n) { it >= programStart }
        return Triple(BooleanArray(n), hr, vitals)
    }

    private fun trimmed(awake: BooleanArray) = awake.indices.filter { awake[it] }

    @Test
    fun aLeadInOfExactlyTheMinimumIsJudgedAndOneShortOfItIsNot() {
        val (judged, hrA, vitalsA) = night(60, programStart = 16) { it < 16 }
        SleepStaging.markEvidenceFreeLeadInAwake(judged, hrA, vitalsA, tuning)
        assertEquals((0..15).toList(), trimmed(judged), "16 epochs: judged, the whole high lead-in is awake")

        val (skipped, hrB, vitalsB) = night(60, programStart = 15) { it < 15 }
        SleepStaging.markEvidenceFreeLeadInAwake(skipped, hrB, vitalsB, tuning)
        assertEquals(emptyList(), trimmed(skipped), "15 epochs: too short to judge, nothing is marked")
    }

    @Test
    fun theTrimStopsAtTheEndOfTheLastSustainedHighRunNotAtTheProgramStart() {
        // A 6-epoch high run at the start, calm after it; a short 5-epoch bump just before the program.
        val (awake, hr, vitals) = night(60, programStart = 30) { it in 0..5 || it in 20..24 }
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        assertEquals((0..5).toList(), trimmed(awake), "only up to the end of the last run of 6; the bump of 5 does not extend it")
    }

    @Test
    fun aHighRunShorterThanTheSustainLengthMarksNothing() {
        val (awake, hr, vitals) = night(60, programStart = 30) { it in 3..7 }
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        assertEquals(emptyList(), trimmed(awake), "5 high epochs in a row is not sustained")
    }

    @Test
    fun aHighRunThatContinuesPastTheProgramStartIsCutThere() {
        // High from 0 to 24 although the program starts at 20: 5 of the 60 vitals-backed epochs, too few to lift the ceiling.
        val (awake, hr, vitals) = night(80, programStart = 20) { it in 0..24 }
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        assertEquals((0..19).toList(), trimmed(awake), "nothing from the program's first epoch on is touched")
    }

    @Test
    fun anIsolatedVitalsEpochIsNotTheStartOfTheProgram() {
        // One stray vitals epoch at 10; the program proper starts at 30. The lead-in is judged from 30, not 10.
        val n = 60
        val hr = List(n) { if (it < 30) high else low }
        val vitals = List(n) { it == 10 || it >= 30 }
        val awake = BooleanArray(n)
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        assertEquals((0..29).toList(), trimmed(awake), "the lone epoch (under the 16-epoch minimum) did not end the lead-in")
    }

    @Test
    fun itOnlyEverAddsAwake() {
        val (awake, hr, vitals) = night(80, programStart = 20) { it < 20 }
        // Awake epochs already there inside the sleep stay awake.
        awake[50] = true
        awake[51] = true
        val before = awake.copyOf()
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        for (i in before.indices) if (before[i]) assertTrue(awake[i], "epoch $i was awake and must stay awake")
        assertEquals((0..19).toList() + listOf(50, 51), trimmed(awake))
    }

    @Test
    fun aLeadInAtTheNightsSleepingHeartRateStaysAsleep() {
        val (awake, hr, vitals) = night(60, programStart = 20) { false }
        SleepStaging.markEvidenceFreeLeadInAwake(awake, hr, vitals, tuning)
        assertEquals(emptyList(), trimmed(awake), "no epoch rises above the sleeping range")
    }

    @Test
    fun theTrimDoesNothingWhenDisabledOrWhenTheInputsDisagreeInLength() {
        val (off, hrA, vitalsA) = night(60, programStart = 20) { it < 20 }
        SleepStaging.markEvidenceFreeLeadInAwake(off, hrA, vitalsA, tuning.copy(evidenceLeadInMinEpochs = 0))
        assertEquals(emptyList(), trimmed(off), "0 disables the trim")

        val (short, hrB, vitalsB) = night(60, programStart = 20) { it < 20 }
        SleepStaging.markEvidenceFreeLeadInAwake(short, hrB.dropLast(1), vitalsB, tuning)
        SleepStaging.markEvidenceFreeLeadInAwake(short, hrB, vitalsB.dropLast(1), tuning)
        assertEquals(emptyList(), trimmed(short), "a vitals or HR list of another length is no input")
    }

    @Test
    fun aRunWithoutAnySleepSpanIsLeftAlone() {
        val n = 60
        val awake = BooleanArray(n) { true }
        SleepStaging.markEvidenceFreeLeadInAwake(awake, List(n) { high }, List(n) { it >= 20 }, tuning)
        assertEquals((0 until n).toList(), trimmed(awake))
    }
}
