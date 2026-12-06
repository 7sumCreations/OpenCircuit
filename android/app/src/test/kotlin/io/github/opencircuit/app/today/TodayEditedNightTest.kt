package io.github.opencircuit.app.today

import io.github.opencircuit.ringkit.SleepEdit
import io.github.opencircuit.ringkit.SleepSegment
import io.github.opencircuit.ringkit.SleepStage
import io.github.opencircuit.ringkit.SleepStaging
import io.github.opencircuit.store.SleepNightExtras
import io.github.opencircuit.store.SleepStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.openInMemory
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A night the wearer edited reads on Today by the times they set, not the ones the ring recorded:
 * the sleep tile's in-bed range and the readings averaged over the night's window both follow the
 * edit. The edit is stored beside the recorded times, so the read must take the shown ones.
 */
class TodayEditedNightTest {

    private val zone = ZoneOffset.UTC
    private val bed = Instant.parse("2026-09-29T22:00:00Z")
    private val wake = Instant.parse("2026-09-30T06:00:00Z")
    private val now = Instant.parse("2026-09-30T10:00:00Z")

    @Test
    fun anEditedNightsWindowOnTodayIsTheEditedWindow() = runBlocking {
        val db = StoreFactory.openInMemory()
        try {
            val timeline = listOf(SleepSegment(bed, wake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), wake.minusSeconds(600), SleepStage.ASLEEP_CORE))
            val store = SleepStore(db)
            store.saveSleepSummary(SleepStaging.summary(timeline), wake, bed, wake, bed.plusSeconds(1_200), wake.minusSeconds(600), SleepNightExtras(hypnogram = timeline), now, zone)
            val editedWake = Instant.parse("2026-09-30T05:00:00Z")
            val times = SleepEdit.Times(bed, bed.plusSeconds(1_200), editedWake)
            val edited = listOf(SleepSegment(bed, editedWake, SleepStage.IN_BED), SleepSegment(bed.plusSeconds(1_200), editedWake, SleepStage.ASLEEP_CORE))
            store.applySleepEditQueuingHealth(wake, times, SleepStaging.summary(edited), edited, now, zone)

            val night = TodayRepository({ db }).load(java.time.LocalDate.parse("2026-09-30"), zone).trends.nights.single()

            assertEquals(bed, night.inBedStart)
            assertEquals(editedWake, night.inBedEnd, "the edited wake, not the recorded 06:00")
        } finally {
            db.close()
        }
    }
}
