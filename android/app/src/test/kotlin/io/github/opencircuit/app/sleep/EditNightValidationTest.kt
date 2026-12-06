package io.github.opencircuit.app.sleep

import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The edit-night sheet's rules in words: every way a proposed edit can fail has its own sentence,
 * the limits are said in clock times, the sentence for a limit names the very limit the picker was
 * offered, and the picker's range and the validator can never disagree because both read the same
 * sheet. Nap sentences and the Health Connect footers are typed here as literals.
 */
class EditNightValidationTest {

    private val zone = ZoneOffset.UTC
    private fun t(text: String): Instant = Instant.parse("2026-06-0${text}Z")

    private val night = SleepEditSource.Night(
        night = t("8T00:00:00"),
        recorded = SleepEdit.RecordedWindow(t("7T22:00:00"), t("8T06:00:00"), t("7T22:30:00"), t("8T05:45:00")),
        current = SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("8T05:45:00")),
        isEdited = false,
        hypnogram = listOf(SleepSegment(t("7T22:30:00"), t("8T05:45:00"), SleepStage.ASLEEP_CORE)),
        recordedHypnogram = emptyList(),
    )
    private val sheet = SleepEditSource.open(night, emptyList())
    private val bounds = sheet.bounds

    private fun words(times: SleepEdit.Times): String {
        val invalid = assertNotNull(sheet.validate(times), "these times must be refused")
        return SleepEditWords.night(invalid, bounds, zone)
    }

    @Test
    fun fellAsleepBeforeInBedIsRefusedInWords() {
        assertEquals("Fell asleep can't be before In bed.", words(SleepEdit.Times(t("7T22:40:00"), t("7T22:10:00"), t("8T05:00:00"))))
    }

    @Test
    fun wakingNotAfterFallingAsleepIsRefusedInWords() {
        assertEquals("Woke up must be after Fell asleep.", words(SleepEdit.Times(t("7T22:00:00"), t("7T23:00:00"), t("7T23:00:00"))))
    }

    @Test
    fun aBedtimeBeforeTheEarliestOfferedNamesThatClockTime() {
        val earliest = bounds.earliest
        val times = SleepEdit.Times(earliest.minusSeconds(3_600), earliest.plusSeconds(3_600), t("8T05:00:00"))
        val clock = "%02d:%02d".format(java.time.LocalTime.ofInstant(earliest, zone).hour, java.time.LocalTime.ofInstant(earliest, zone).minute)
        assertEquals("Bedtime can't be earlier than $clock.", words(times))
    }

    @Test
    fun aWakeAfterTheLatestOfferedNamesThatClockTime() {
        val latest = bounds.latest
        val times = SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), latest.plusSeconds(1_800))
        val clock = "%02d:%02d".format(java.time.LocalTime.ofInstant(latest, zone).hour, java.time.LocalTime.ofInstant(latest, zone).minute)
        assertEquals("Wake time can't be later than $clock.", words(times))
    }

    @Test
    fun anAsleepWindowUnderThirtyMinutesIsTooShort() {
        assertEquals("That window is too short for a night.", words(SleepEdit.Times(t("7T22:00:00"), t("7T22:30:00"), t("7T22:50:00"))))
    }

    @Test
    fun everyInvalidKindHasItsOwnNonEmptySentenceAndNoneRepeatsAnother() {
        val all = listOf(
            SleepEdit.Invalid.EndNotAfterStart, SleepEdit.Invalid.OnsetBeforeBedtime, SleepEdit.Invalid.WakeNotAfterOnset,
            SleepEdit.Invalid.StartBeforeEarliest, SleepEdit.Invalid.EndAfterLatest, SleepEdit.Invalid.TooShort(30), SleepEdit.Invalid.TooLong(720),
        ).map { SleepEditWords.night(it, bounds, zone) }
        assertTrue(all.all { it.isNotBlank() })
        assertEquals(all.size, all.toSet().size, "one sentence per kind: $all")
        assertEquals("Time in bed can't be longer than 12 h 0 m.", SleepEditWords.night(SleepEdit.Invalid.TooLong(720), bounds, zone))
    }

    @Test
    fun thePickersRangeAndTheValidatorAreTheSameFunctionOfTheSameSheet() {
        // The edges the picker offers are valid; one minute beyond either edge is refused. Only a valid window may be saved.
        val onset = t("7T22:30:00")
        assertNull(sheet.validate(SleepEdit.Times(bounds.earliest, maxOf(bounds.earliest, onset), t("8T05:45:00"))))
        assertNull(sheet.validate(SleepEdit.Times(t("7T22:00:00"), onset, bounds.latest)))
        assertFalse(sheet.validate(SleepEdit.Times(bounds.earliest.minusSeconds(60), onset, t("8T05:45:00"))) == null)
        assertFalse(sheet.validate(SleepEdit.Times(t("7T22:00:00"), onset, bounds.latest.plusSeconds(60))) == null)
    }

    @Test
    fun theBoundsFooterStatesTheWindowInClockTimes() {
        val footer = SleepEditWords.boundsFooter(bounds, zone)
        val from = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT).withZone(zone).format(bounds.earliest)
        val to = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT).withZone(zone).format(bounds.latest)
        assertTrue(footer.startsWith("You can edit between $from"), footer)
        assertTrue(" and $to" in footer, footer)
    }

    @Test
    fun theNightFooterSaysWhatASaveDoesForHealthConnectAndThatItIsQueuedWhenTheSwitchIsOff() {
        assertEquals("Saving replaces this night in Health Connect.", SleepEditWords.nightFooter(healthOn = true))
        assertEquals("Health Connect is off; this edit is queued and is written when you turn it on.", SleepEditWords.nightFooter(healthOn = false))
    }

    @Test
    fun theNapSentencesAndTheHealthConnectFootersAreTheApprovedWords() {
        assertEquals("Adding a nap records it as sleep in Health Connect.", SleepEditWords.napFooter(editing = false, healthOn = true))
        assertEquals("Editing replaces this nap in Health Connect.", SleepEditWords.napFooter(editing = true, healthOn = true))
        val off = "Health Connect is off; this nap stays in OpenCircuit until you turn it on."
        assertEquals(off, SleepEditWords.napFooter(editing = false, healthOn = false))
        assertEquals(off, SleepEditWords.napFooter(editing = true, healthOn = false))
        listOf(true, false).forEach { on -> listOf(true, false).forEach { e -> assertFalse("left as-is" in SleepEditWords.napFooter(e, on)) } }
    }
}
