package io.github.opencircuit.app.live

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the beating-heart rule must hold in Kotlin beyond its vectors: a clock before the epoch, a
 * phase that is not a number or is outside one beat, a bpm of zero or below, and no reading of the
 * phone's own clock (the caller passes the time in, so a test and a reduced-motion switch can drive it).
 */
class BeatScaleGuardTest {

    private fun close(expected: Double, actual: Double, what: String) = assertEquals(expected, actual, 1e-9, what)

    @Test
    fun aClockBeforeTheEpochStillGivesAPhaseInsideOneBeat() {
        close(0.75, BeatScale.phase(-0.25, 60), "-0.25 s is three quarters into the beat before")
        close(0.0, BeatScale.phase(-3.0, 60), "a negative time on a beat")
    }

    @Test
    fun aPhaseThatIsNotANumberRests() {
        close(1.0, BeatScale.scale(60, Double.NaN), "NaN")
        close(1.0, BeatScale.scale(60, Double.POSITIVE_INFINITY), "infinity")
        close(0.0, BeatScale.phase(Double.NaN, 60), "a NaN clock reads as the start of a beat")
    }

    @Test
    fun aPhaseOutsideOneBeatWrapsIntoIt() {
        close(BeatScale.scale(60, 0.1), BeatScale.scale(60, 1.1), "1.1 is 0.1 of the next beat")
        close(BeatScale.scale(60, 0.1), BeatScale.scale(60, -0.9), "-0.9 is 0.1 of the beat before")
    }

    @Test
    fun aZeroOrNegativeBpmIsHeldToTheLowestBeat() {
        close(2.0, BeatScale.periodSeconds(0), "0 bpm")
        close(2.0, BeatScale.periodSeconds(-5), "a negative bpm")
    }

    @Test
    fun theHeartNeverShrinksAndNeverGrowsPastTheStatedPeak() {
        var phase = 0.0
        while (phase < 1.0) {
            val s = BeatScale.scale(75, phase)
            assertTrue(s >= 1.0 && s <= 1.14 + 1e-9, "phase $phase gave $s")
            phase += 0.0025
        }
    }

    @Test
    fun theRuleReadsNoAmbientClock() {
        val source = File("src/main/kotlin/io/github/opencircuit/app/live/BeatScale.kt")
        assertTrue(source.isFile)
        val ambient = Regex("""currentTimeMillis\(|nanoTime\(|\.now\(|SystemClock|systemDefault\(""")
        assertEquals(emptyList(), source.readLines().filter { ambient.containsMatchIn(it) })
    }
}
