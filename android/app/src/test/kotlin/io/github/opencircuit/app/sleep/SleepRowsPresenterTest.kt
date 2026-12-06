package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SkinTempBaseline
import io.github.opencircuit.ringkit.SleepEdit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every row of the Sleep card, from plain values: the stage bar and its legend, the asleep caption,
 * the overnight averages, stage heart rates, stress, the sleep-apnea card (hidden entirely with no
 * valid window), skin temperature against the usual, movement, naps and the efficiency footer; the
 * night strip; and the rule that a notice computed for another night is never shown under this one.
 * Each row has its own words for a night with nothing to show. Expected texts are typed literals.
 */
class SleepRowsPresenterTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-06T09:00:00Z")

    private fun at(text: String): Instant = Instant.parse(text)

    private val key = at("2026-12-06T00:00:00Z")

    private fun night(
        deep: Int = 92, light: Int = 204, rem: Int = 77, awake: Int = 49,
        hr: List<Int> = listOf(49, 54, 58, 63),
        stress: Int = 24,
        levels: List<Int> = emptyList(),
        skin: Double = 0.0,
        osa: SleepNightInput.OsaInput? = null,
        onset: Instant = at("2026-12-05T23:04:00Z"),
        measuredInBed: Double = 25_320.0,
        efficiency: Double = 0.88,
    ) = SleepNightInput(
        night = key,
        inBedStart = at("2026-12-05T22:45:00Z"), inBedEnd = at("2026-12-06T05:47:00Z"), onset = onset, wake = at("2026-12-06T05:39:00Z"),
        asleepMin = deep + light + rem, deepMin = deep, lightMin = light, remMin = rem, awakeMin = awake,
        efficiency = efficiency, sleepScore = 78, stressScore = stress, feelScore = 0,
        hypnogram = emptyList(), isEdited = false,
        hrDeep = hr[0], hrLight = hr[1], hrRem = hr[2], hrAwake = hr[3],
        movementLevels = levels, skinTempC = skin, osa = osa, measuredInBedSeconds = measuredInBed,
    )

    private fun present(
        n: SleepNightInput = night(),
        detail: SleepDetail = SleepDetail(),
        notices: SleepNoticeResult? = null,
        locale: Locale? = null,
    ): SleepUiState {
        val old = Locale.getDefault()
        if (locale != null) Locale.setDefault(locale)
        try {
            return SleepPresenter.present(SleepInput(SleepStored(n, n.night, detail = detail), at("2026-12-06T08:30:00Z"), true, now, utc, notices))
        } finally {
            Locale.setDefault(old)
        }
    }

    private fun ui(n: SleepNightInput = night(), detail: SleepDetail = SleepDetail()) = assertNotNull(present(n, detail).night)

    // Stage bar and legend

    @Test
    fun theStageBarListsDeepLightRemAwakeInThatOrderWithTheirTimesAndShares() {
        val bar = ui().stageBar
        assertEquals(listOf("Deep", "Light", "REM", "Awake"), bar.map { it.stage })
        assertEquals(listOf("1 h 32 m", "3 h 24 m", "1 h 17 m", "49 m"), bar.map { it.text })
        // 92 of 422 staged minutes.
        assertEquals(0.218f, bar[0].fraction, 0.001f)
        assertEquals(1.0f, bar.sumOf { it.fraction.toDouble() }.toFloat(), 0.001f)
    }

    @Test
    fun aNightWithNoStageMinutesHasNoStageBar() {
        assertEquals(emptyList(), ui(night(deep = 0, light = 0, rem = 0, awake = 0)).stageBar)
    }

    // Caption

    @Test
    fun theCaptionIsTheAsleepRangeAndTheLatencyNotTheInBedRange() {
        assertEquals("Asleep 23:04–05:39 · 19m to fall asleep", ui().caption)
    }

    @Test
    fun aNightWithAHoleInItSaysBetweenNotADashAndNamesNoGapLength() {
        val caption = assertNotNull(ui(night(measuredInBed = 14_000.0)).caption)
        assertTrue(caption.startsWith("Asleep between 23:04 and 05:39 · nothing was recorded across part of that"), caption)
    }

    @Test
    fun aNightWithNoOnsetHasNoCaption() {
        assertNull(ui(night(onset = SleepEdit.DISTANT_PAST)).caption)
    }

    // Overnight averages

    @Test
    fun theOvernightAveragesRoundHrHrvAndSpo2ToWholeNumbersAndBreathingToATenth() {
        val stats = ui(detail = SleepDetail(overnight = Overnight(heartRate = 54.3, hrv = 46.4, spo2 = 0.957, respiratory = 14.83))).overnight.stats
        assertEquals(
            listOf(Stat("HR", "54", "bpm"), Stat("HRV", "46", "ms"), Stat("SpO₂", "96", "%"), Stat("Breathing", "14.8", "breaths / min")),
            stats,
        )
    }

    @Test
    fun aMetricWithNoReadingIsLeftOutAndAllOfThemMissingGivesTheEmptyWords() {
        val partial = ui(detail = SleepDetail(overnight = Overnight(heartRate = 54.0))).overnight
        assertEquals(listOf("HR"), partial.stats.map { it.label })
        assertNull(partial.empty)
        val none = ui().overnight
        assertEquals(emptyList(), none.stats)
        assertEquals("No heart rate, HRV, blood oxygen or breathing readings were recorded overnight.", none.empty)
    }

    @Test
    fun numbersUseADotWhateverTheDevicesLanguageIs() {
        val state = present(detail = SleepDetail(overnight = Overnight(respiratory = 14.83), skin = SkinInput(nightlyC = 35.4, baselineC = 35.1, offsetC = 0.3)), locale = Locale.GERMANY)
        assertEquals("14.8", state.night!!.overnight.stats.single().value)
        assertEquals("35.4 °C", state.night!!.skin.value)
    }

    // Stage heart rate

    @Test
    fun stageHeartRateListsEachStageThatHasAValue() {
        assertEquals(listOf("Deep" to "49 bpm", "Light" to "54 bpm", "REM" to "58 bpm", "Awake" to "63 bpm"), ui().stageHr.rows)
        val two = ui(night(hr = listOf(0, 54, 0, 63))).stageHr
        assertEquals(listOf("Light" to "54 bpm", "Awake" to "63 bpm"), two.rows)
        assertNull(two.empty)
    }

    @Test
    fun noStageHeartRatesGivesTheEmptyWords() {
        val none = ui(night(hr = listOf(0, 0, 0, 0))).stageHr
        assertEquals(emptyList(), none.rows)
        assertEquals("No stage heart rates were stored for this night.", none.empty)
    }

    // Stress

    @Test
    fun stressShowsTheScoreItsBandWordAndWhereItSitsAmongTheFourBands() {
        val stress = ui().stress
        assertEquals(24, stress.score)
        assertEquals("Relaxed", stress.band)
        assertEquals(listOf("Relaxed", "Normal", "Medium", "High"), stress.bands)
        assertEquals(0, stress.activeBand)
        assertEquals(3, ui(night(stress = 85)).stress.activeBand)
        assertEquals("Medium", ui(night(stress = 60)).stress.band)
    }

    @Test
    fun aNightWithNoStressEstimateSaysSo() {
        val none = ui(night(stress = 0)).stress
        assertNull(none.score)
        assertEquals("No stress estimate for this night.", none.empty)
    }

    // Sleep apnea

    @Test
    fun theSleepApneaCardIsHiddenEntirelyWithNoValidWindow() {
        assertNull(ui().osa)
    }

    @Test
    fun theSleepApneaCardIsTaggedExperimentalAndNotADiagnosis() {
        val osa = assertNotNull(ui(night(osa = SleepNightInput.OsaInput(validWindows = 12, avgSpO2 = 95.2, minSpO2 = 91.4, timeBelow90Seconds = 190.0, odi = 2.14))).osa)
        assertEquals("Experimental", osa.tag)
        assertEquals(
            listOf(Stat("Avg", "95", "%"), Stat("Min", "91", "%"), Stat("Below 90%", "3", "min"), Stat("ODI", "2.1", "/ h")),
            osa.stats,
        )
        assertEquals("Estimate from the ring's overnight PPG, not a medical diagnosis. See a clinician for a sleep-apnea evaluation.", osa.caption)
    }

    // Skin temperature

    @Test
    fun skinTemperatureIsShownAgainstTheUsualInWords() {
        val offsets = listOf(SkinOffset(at("2026-12-05T00:00:00Z"), -0.2), SkinOffset(key, 0.3))
        val skin = ui(night(skin = 35.4), SleepDetail(skin = SkinInput(35.4, 35.1, 0.3, SkinTempBaseline.DeviationBand.NORMAL, offsets, true))).skin
        assertEquals("35.4 °C", skin.value)
        assertEquals("+0.3 °C vs usual", skin.versus)
        assertEquals("Within your usual range.", skin.sentence)
        assertEquals(listOf("Sat 5", "Sun 6"), skin.offsets.map { it.label })
        assertNull(skin.empty)
    }

    @Test
    fun aWarmNightIsSaidToBeWarmerThanUsual() {
        val skin = ui(night(skin = 36.5), SleepDetail(skin = SkinInput(36.5, 35.0, 1.5, SkinTempBaseline.DeviationBand.ABNORMAL_RISE, emptyList(), true))).skin
        assertEquals("+1.5 °C vs usual", skin.versus)
        assertEquals("Warmer than your usual.", skin.sentence)
    }

    @Test
    fun withNoUsualYetTheTemperatureShowsAloneAndSaysWhen() {
        val skin = ui(night(skin = 35.4), SleepDetail(skin = SkinInput(nightlyC = 35.4, anyNightHasTemp = true))).skin
        assertEquals("35.4 °C", skin.value)
        assertNull(skin.versus)
        assertEquals("Your usual appears after three earlier nights with a temperature.", skin.sentence)
        assertEquals(emptyList(), skin.offsets)
    }

    @Test
    fun aNightWithNoSkinTemperatureSaysWhyAndShowsNoValue() {
        val skin = ui().skin
        assertNull(skin.value)
        assertEquals("No skin temperature for this night. It is only recorded while the ring stays connected, and there were not enough readings to compare.", skin.empty)
    }

    // Movement

    @Test
    fun movementSaysHowStillTheNightWasAndCountsTheActiveSpells() {
        // 10 epochs: 7 still, 1 light, 2 active as two separate spells.
        val movement = ui(night(levels = listOf(0, 0, 2, 0, 0, 1, 0, 0, 2, 0))).movement
        assertEquals(listOf(0, 0, 2, 0, 0, 1, 0, 0, 2, 0), movement.levels)
        assertEquals("Still for 70% of the night, with 2 restless spells.", movement.summary)
    }

    @Test
    fun oneActiveSpellIsSingularAndAStillNightHasNoSpells() {
        // Two active epochs side by side are one spell; 7 of 10 epochs are still.
        assertEquals("Still for 70% of the night, with 1 restless spell.", ui(night(levels = listOf(0, 0, 0, 0, 2, 2, 1, 0, 0, 0))).movement.summary)
        assertEquals("Still for 100% of the night, with no restless spells.", ui(night(levels = listOf(0, 0, 0, 0))).movement.summary)
    }

    @Test
    fun aNightWithNoMovementDataSaysSo() {
        val none = ui().movement
        assertNull(none.summary)
        assertEquals("No movement was recorded for this night.", none.empty)
    }

    // Naps

    @Test
    fun napsListTheirClockTimesLengthAndWhoAddedThem() {
        val naps = listOf(
            NapInput(at("2026-12-06T10:15:00Z"), at("2026-12-06T10:50:00Z"), 35, manuallyAdded = true, edited = false),
            NapInput(at("2026-12-06T13:30:00Z"), at("2026-12-06T14:05:00Z"), 30, manuallyAdded = false, edited = true),
            NapInput(at("2026-12-06T16:00:00Z"), at("2026-12-06T16:20:00Z"), 20, manuallyAdded = false, edited = false),
        )
        val ui = ui(detail = SleepDetail(naps = naps)).naps
        assertEquals("3 naps · 1 h 25 m asleep", ui.heading)
        assertEquals(listOf("10:15–10:50 · 35 m · Added", "13:30–14:05 · 30 m · Edited", "16:00–16:20 · 20 m"), ui.rows)
        assertNull(ui.empty)
    }

    @Test
    fun noNapsSaysSoAndOneNapIsSingular() {
        assertEquals("No naps this day.", ui().naps.empty)
        assertEquals("1 nap · 35 m asleep", ui(detail = SleepDetail(naps = listOf(NapInput(at("2026-12-06T10:15:00Z"), at("2026-12-06T10:50:00Z"), 35, true, false)))).naps.heading)
    }

    // Efficiency

    @Test
    fun theFooterStatesTheEfficiencyAsAnEstimate() {
        assertEquals("88% efficiency · est.", ui().efficiency)
    }

    // Strip

    private fun stripData() = SleepStripData(
        nights = listOf(StripNight(at("2026-12-03T00:00:00Z"), 342), StripNight(at("2026-12-05T00:00:00Z"), 410), StripNight(key, 373)),
        from = LocalDate.parse("2026-12-02"),
        to = LocalDate.parse("2026-12-06"),
        previous = at("2026-12-05T00:00:00Z"),
        next = null,
        hasEarlier = true,
    )

    @Test
    fun theStripHasOneCellPerDayWithAStubForADayWithNoNightAndTheShownNightSelected() {
        val strip = assertNotNull(present(detail = SleepDetail(strip = stripData())).strip)
        assertEquals(listOf("2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05", "2026-12-06").map(LocalDate::parse), strip.days.map { it.day })
        assertEquals(listOf(null, 342, null, 410, 373), strip.days.map { it.asleepMin })
        assertEquals(listOf(false, false, false, false, true), strip.days.map { it.selected })
        assertEquals(LocalDate.parse("2026-12-06"), strip.selected)
        assertEquals(LocalDate.parse("2026-12-05"), strip.previous)
        assertNull(strip.next)
        assertTrue(strip.hasEarlier)
        assertEquals("Wed 2", strip.days.first().label)
    }

    @Test
    fun aStubIsDescribedAsHavingNoSleepAndANightWithItsHours() {
        val days = assertNotNull(present(detail = SleepDetail(strip = stripData())).strip).days
        assertEquals("Wednesday 2 December, no sleep stored", days[0].description)
        assertEquals("Thursday 3 December, 5 h 42 m asleep", days[1].description)
        assertEquals(0f, days[0].fraction)
        assertTrue(days[1].fraction > 0f && days[1].fraction < 1f)
    }

    @Test
    fun aPickedDayWithNoNightIsTheSelectedStubWhenTheStripCoversIt() {
        val stored = SleepStored(night = null, newestNight = key, day = LocalDate.parse("2026-12-04"), detail = SleepDetail(strip = stripData()))
        val state = SleepPresenter.present(SleepInput(stored, null, true, now, utc))
        assertEquals(LocalDate.parse("2026-12-04"), assertNotNull(state.strip).selected)
        assertTrue(assertNotNull(state.strip).days.single { it.selected }.asleepMin == null)
        assertNotNull(state.empty)
    }

    @Test
    fun noNightStoredAtAllHasNoStrip() {
        assertNull(SleepPresenter.present(SleepInput(SleepStored(null, null), null, true, now, utc)).strip)
    }

    // Notices are tagged

    private val notice = SleepNotice(NoticeKind.BACK_EDGE, "Nothing was recorded between 05:47 and 07:47")

    @Test
    fun noticesForThisNightAreShownAndThoseForAnotherNightAreNot() {
        val mine = SleepNoticeResult(key, SleepNotice(NoticeKind.NOT_SYNCED, "Not synced yet."), listOf(notice))
        val shown = assertNotNull(present(notices = mine).night)
        assertEquals(listOf(notice), shown.notices)
        assertEquals(NoticeKind.NOT_SYNCED, shown.recency!!.kind)

        val stale = SleepNoticeResult(at("2026-12-05T00:00:00Z"), SleepNotice(NoticeKind.MISSED, "No sleep recorded"), listOf(notice))
        val hidden = assertNotNull(present(notices = stale).night)
        assertEquals(emptyList(), hidden.notices)
        assertNull(hidden.recency)
        assertFalse(present(notices = null).night!!.notices.isNotEmpty())
    }
}
