package io.github.opencircuit.ringkit

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A still, calm evening on the sofa is not sleep.
 *
 * The motion detector finds the in-bed block from stillness alone, and staging's HR wake gate reads
 * an epoch as awake only when its smoothed HR sits 18 bpm above the block's own sleeping floor. A
 * seated evening at a calm HR is both still and below that bar, and the only lead-in trim
 * (`markDescentOnsetAwake`) looks for the settle within the first two hours of the block — so an
 * evening longer than that was staged as asleep from the moment the wearer sat down.
 *
 * The ring itself says when it started measuring sleep: its SpO2 duty cycle emits strict
 * sleep-vitals epochs only while the sleep program runs (PROTOCOL.md "SpO2 DUTY CYCLE"). An evidence-
 * free lead-in before that program starts is awake wherever its HR stays above the night's own
 * sleeping range for a sustained run. These fixtures are synthetic, built on the raw byte path, in
 * UTC+7 with 150 s epochs; every bpm here is invented.
 */
class SleepStagingEveningLeadInTest {

    private val zone = ZoneOffset.ofHours(7)
    private val day = LocalDate.of(2026, 10, 24)
    private val step = BulkRecord.EPOCH_SECONDS.toLong()

    private fun at(h: Int, m: Int, nextDay: Boolean = false): Instant =
        (if (nextDay) day.plusDays(1) else day).atTime(LocalTime.of(h, m)).atZone(zone).toInstant()

    /** One epoch on the raw byte path. [vitals] = the strict sleep-vitals template (an SpO2 read in `[8]`). */
    private fun rec(t: Instant, hr: Int, vitals: Boolean, motion: IntArray): BulkRecord {
        val b = ByteArray(BulkRecord.LENGTH)
        val counter = t.epochSecond - Command.SYNC_EPOCH
        b[0] = (counter shr 24).toByte(); b[1] = ((counter shr 16) and 0xFF).toByte()
        b[2] = ((counter shr 8) and 0xFF).toByte(); b[3] = (counter and 0xFF).toByte()
        b[4] = hr.toByte()
        b[5] = (if (vitals) 55 else 40).toByte()
        b[6] = 8
        b[7] = (15 * 8).toByte()
        b[8] = (if (vitals) 0x60 else 0x12).toByte()
        for (k in 0 until 5) b[10 + k] = motion[k].toByte()
        return BulkRecord.of(b)!!
    }

    private val idle = listOf(intArrayOf(1, 2, 1, 1, 2), intArrayOf(2, 1, 1, 2, 1), intArrayOf(1, 1, 2, 1, 1))
    private val asleepStill = intArrayOf(1, 1, 1, 1, 1)
    private val moving = listOf(intArrayOf(20, 35, 15, 40, 25), intArrayOf(30, 18, 42, 22, 28))

    private enum class Phase { ACTIVE, EVENING, LEAD_IN_DROP, SLEEP, WAKE }

    /**
     * Epochs from [from] to [to] (exclusive) in [phase]. EVENING is seated and still with a calm
     * 62–66 bpm and no sleep-vitals; LEAD_IN_DROP is asleep by HR (50–58) but before the ring's sleep
     * program starts; SLEEP is 50–58 bpm with the 1:1 sleep-vitals/activity alternation.
     */
    private fun phase(from: Instant, to: Instant, phase: Phase): List<BulkRecord> {
        val out = mutableListOf<BulkRecord>()
        var t = from
        var i = 0
        while (t.isBefore(to)) {
            val sleepHR = (54 + 4 * sin(2 * PI * i / 36)).roundToInt()
            out += when (phase) {
                Phase.ACTIVE -> rec(t, 82 + (i % 4) * 2, vitals = false, motion = moving[i % 2])
                Phase.EVENING -> rec(t, listOf(62, 64, 66, 63, 65)[i % 5], vitals = false, motion = idle[i % 3])
                Phase.LEAD_IN_DROP -> rec(t, sleepHR, vitals = false, motion = asleepStill)
                Phase.SLEEP -> rec(t, sleepHR, vitals = i % 2 == 0, motion = asleepStill)
                Phase.WAKE -> rec(t, 74 + (i % 5) * 2, vitals = false, motion = moving[i % 2])
            }
            t = t.plusSeconds(step)
            i++
        }
        return out
    }

    private fun stage(records: List<BulkRecord>): List<SleepSegment> =
        NightStager.stage(records, archive = records, zone = zone)

    private fun minutes(d: Duration): Long = d.toMinutes()

    /** The fault: sat still and calm from 19:00, asleep 23:30–06:00. Onset must be the sleep, not the sofa. */
    @Test
    fun aCalmStillEveningBeforeTheSleepProgramIsNotSleep() {
        val night = phase(at(17, 30), at(19, 0), Phase.ACTIVE) +
            phase(at(19, 0), at(23, 30), Phase.EVENING) +
            phase(at(23, 30), at(6, 0, nextDay = true), Phase.SLEEP) +
            phase(at(6, 0, nextDay = true), at(7, 0, nextDay = true), Phase.WAKE)
        val segs = stage(night)
        val window = assertNotNull(SleepStaging.sleepWindow(segs), "the night is kept and has a sleep window")
        val asleep = minutes(SleepStaging.totalAsleep(segs))
        // Onset may sit at most two epochs off 23:30: the wake gate reads a ±2-epoch rolling median of HR.
        val tolerance = Duration.ofSeconds(2 * step)
        assertTrue(!window.onset.isBefore(at(23, 0)), "onset ${window.onset.atZone(zone)} must not be on the sofa (≥ 23:00)")
        assertTrue(
            Duration.between(at(23, 30), window.onset).abs() <= tolerance,
            "onset ${window.onset.atZone(zone)} should be 23:30 ± two epochs",
        )
        assertTrue(asleep in 360L..400L, "asleep $asleep min should be ≈ 6.5 h (390 min), not the ~11 h of the whole still block")
    }

    /** Guard: a real early sleeper whose ring starts its sleep program at 21:00 keeps a 21:00 onset. */
    @Test
    fun anEarlySleeperWithSleepVitalsFrom21KeepsTheEarlyOnset() {
        val night = phase(at(17, 0), at(21, 0), Phase.ACTIVE) +
            phase(at(21, 0), at(6, 0, nextDay = true), Phase.SLEEP) +
            phase(at(6, 0, nextDay = true), at(7, 0, nextDay = true), Phase.WAKE)
        val segs = stage(night)
        val window = assertNotNull(SleepStaging.sleepWindow(segs))
        assertTrue(
            Duration.between(at(21, 0), window.onset).abs() <= Duration.ofSeconds(2 * step),
            "onset ${window.onset.atZone(zone)} should stay at 21:00",
        )
        assertTrue(minutes(SleepStaging.totalAsleep(segs)) >= 510L, "≈ 9 h asleep must survive")
    }

    /** The kill switch: `evidenceLeadInMinEpochs = 0` restores upstream, which reads the sofa as sleep. */
    @Test
    fun theSwitchOffRestoresUpstreamsSofaOnset() {
        val night = phase(at(17, 30), at(19, 0), Phase.ACTIVE) +
            phase(at(19, 0), at(23, 30), Phase.EVENING) +
            phase(at(23, 30), at(6, 0, nextDay = true), Phase.SLEEP) +
            phase(at(6, 0, nextDay = true), at(7, 0, nextDay = true), Phase.WAKE)
        val off = SleepStaging.classify(night, tuning = SleepStaging.Tuning.DEFAULT.copy(evidenceLeadInMinEpochs = 0))
        val onset = assertNotNull(SleepStaging.sleepWindow(off)).onset
        assertTrue(onset.isBefore(at(19, 30)), "premise: without the rule onset is on the sofa, was ${onset.atZone(zone)}")
    }

    /** A run with no sleep-vitals anywhere is left to the existing passes: the rule needs the ring's witness. */
    @Test
    fun aRunWithNoSleepVitalsIsUntouched() {
        val night = phase(at(17, 30), at(19, 0), Phase.ACTIVE) +
            phase(at(19, 0), at(23, 30), Phase.EVENING) +
            phase(at(23, 30), at(6, 0, nextDay = true), Phase.LEAD_IN_DROP) +
            phase(at(6, 0, nextDay = true), at(7, 0, nextDay = true), Phase.WAKE)
        val off = SleepStaging.classify(night, tuning = SleepStaging.Tuning.DEFAULT.copy(evidenceLeadInMinEpochs = 0))
        assertEquals(off, SleepStaging.classify(night))
    }

    /**
     * Guard: asleep from 21:00 by HR, but the ring's sleep program only starts at 23:00. The lead-in
     * carries no sleep-vitals, yet its HR is already at the sleeping level — it is sleep and stays.
     */
    @Test
    fun aLeadInAlreadyAtSleepingHeartRateStaysAsleepWithoutSleepVitals() {
        val night = phase(at(17, 0), at(21, 0), Phase.ACTIVE) +
            phase(at(21, 0), at(23, 0), Phase.LEAD_IN_DROP) +
            phase(at(23, 0), at(6, 0, nextDay = true), Phase.SLEEP) +
            phase(at(6, 0, nextDay = true), at(7, 0, nextDay = true), Phase.WAKE)
        val segs = stage(night)
        val window = assertNotNull(SleepStaging.sleepWindow(segs))
        assertTrue(
            Duration.between(at(21, 0), window.onset).abs() <= Duration.ofSeconds(2 * step),
            "onset ${window.onset.atZone(zone)} should stay at 21:00",
        )
    }
}
