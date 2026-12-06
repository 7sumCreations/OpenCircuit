package io.github.opencircuit.app.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The hero's beating heart: it exists only while heart rate is live, beats to the live number, and
 * is still when there is no number, when the reading is not a fresh live one, or when the phone
 * asks for reduced motion. Expected numbers are typed literals, not computed from the rule.
 */
class HeroHeartTest {

    private fun hero(live: Boolean, value: String?, status: String? = null) = TodayUiState(
        heartRateLive = live,
        heartRate = ReadingUi(label = "Heart rate", value = value, unit = "bpm", status = status),
    )

    @Test
    fun theHeartIsThereOnlyWhileHeartRateIsLive() {
        assertTrue(HeroHeart.shown(hero(live = true, value = "72")))
        assertFalse(HeroHeart.shown(hero(live = false, value = "72")))
        assertFalse(HeroHeart.shown(TodayUiState()))
    }

    @Test
    fun aFreshLiveNumberIsTheBpmTheHeartBeatsTo() {
        assertEquals(72, HeroHeart.bpm(hero(live = true, value = "72")))
        assertEquals(30, HeroHeart.bpm(hero(live = true, value = "30")))
    }

    @Test
    fun noBpmWhenNotLiveOrWithoutANumberOrNotAFreshLiveOne() {
        assertNull(HeroHeart.bpm(hero(live = false, value = "72")), "stored number, not live")
        assertNull(HeroHeart.bpm(hero(live = true, value = null)), "live but no number yet")
        assertNull(HeroHeart.bpm(hero(live = true, value = "—")), "not a number")
        assertNull(HeroHeart.bpm(hero(live = true, value = "0")), "zero is no pulse")
        assertNull(HeroHeart.bpm(hero(live = true, value = "-5")), "negative is no pulse")
        assertNull(HeroHeart.bpm(hero(live = true, value = "72", status = "Live · warming up")), "warming up")
        assertNull(HeroHeart.bpm(hero(live = true, value = "72", status = "Live · no signal from the ring")), "no signal")
    }

    @Test
    fun theHeartIsLargerAtThePeakOfABeatAndAtRestAfterIt() {
        // 60 bpm: one beat a second, the peak a tenth of the way in.
        assertEquals(1.14, HeroHeart.scale(bpm = 60, animate = true, seconds = 0.1), 1e-9)
        assertEquals(1.0, HeroHeart.scale(bpm = 60, animate = true, seconds = 0.5), 1e-9)
        assertEquals(1.0, HeroHeart.scale(bpm = 60, animate = true, seconds = 0.0), 1e-9)
        // 120 bpm: the peak is a twentieth of a second in.
        assertEquals(1.14, HeroHeart.scale(bpm = 120, animate = true, seconds = 0.05), 1e-9)
    }

    @Test
    fun stillUnderReducedMotionAtEveryMomentOfABeat() {
        for (seconds in listOf(0.0, 0.05, 0.1, 0.15, 0.5, 0.99)) {
            assertEquals(1.0, HeroHeart.scale(bpm = 60, animate = false, seconds = seconds), 0.0, "t=$seconds")
        }
    }

    @Test
    fun stillWithNoBpmAtEveryMomentOfABeat() {
        for (seconds in listOf(0.0, 0.05, 0.1, 0.15, 0.5, 0.99)) {
            assertEquals(1.0, HeroHeart.scale(bpm = null, animate = true, seconds = seconds), 0.0, "t=$seconds")
        }
    }

    @Test
    fun aNonsenseClockRestsInsteadOfThrowing() {
        assertEquals(1.0, HeroHeart.scale(bpm = 72, animate = true, seconds = Double.NaN), 0.0)
        assertEquals(1.0, HeroHeart.scale(bpm = 72, animate = true, seconds = Double.POSITIVE_INFINITY), 0.0)
    }
}
