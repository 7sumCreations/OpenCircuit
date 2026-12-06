package io.github.opencircuit.store

import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The post-wake heart-rate read a night's notice needs: `samples(HEART_RATE, inBedEnd, inBedEnd + 5
 * minutes)` on a night 40 days old returns the same five readings it would on last night — every
 * reading from the wake minute up to but not including the sixth minute, none from before it, none
 * of another night's. Readings are kept for good, so age alone changes nothing.
 */
class PostWakeHeartRateReadTest {

    private val zone = ZoneOffset.UTC
    private val inBedEnd = Instant.parse("2026-10-27T06:30:00Z") // 40 days before the morning of 2026-12-06
    private val recordedAt = inBedEnd.plusSeconds(3_600)

    /** One reading a minute from 30 minutes before the wake to 30 minutes after it; the value is its minute offset + 100. */
    private fun night(wake: Instant): List<QuantitySample> =
        (-30..30).map { QuantitySample(MetricKind.HEART_RATE, wake.plusSeconds(it * 60L), value = 100.0 + it) }

    @Test
    fun aFortyDayOldNightReadsItsFiveMinutesAfterWake() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = LocalStore(db)
            store.ingest(night(inBedEnd), recordedAt, zone)

            val read = store.samples(MetricKind.HEART_RATE, inBedEnd, inBedEnd.plusSeconds(5 * 60))

            assertEquals(listOf(100.0, 101.0, 102.0, 103.0, 104.0), read.map { it.value })
            assertEquals(inBedEnd, read.first().start, "the wake minute itself is read")
            assertEquals(inBedEnd.plusSeconds(4 * 60), read.last().start, "the sixth minute is not")
        }
    }

    @Test
    fun anotherNightsReadingsAreNotReadAsThisNightsMorning() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = LocalStore(db)
            val nextWake = inBedEnd.plusSeconds(24 * 3_600L)
            store.ingest(night(inBedEnd) + night(nextWake).map { it.copy(value = it.value + 500) }, nextWake.plusSeconds(3_600), zone)

            val read = store.samples(MetricKind.HEART_RATE, inBedEnd, inBedEnd.plusSeconds(5 * 60))

            assertEquals(listOf(100.0, 101.0, 102.0, 103.0, 104.0), read.map { it.value }, "only the 40-day-old morning")
        }
    }

    @Test
    fun aNightWithNoReadingsAfterWakeReadsEmpty() = runBlocking<Unit> {
        withInMemoryStore { db ->
            val store = LocalStore(db)
            store.ingest(night(inBedEnd).filter { it.start < inBedEnd }, recordedAt, zone)

            assertEquals(emptyList(), store.samples(MetricKind.HEART_RATE, inBedEnd, inBedEnd.plusSeconds(5 * 60)))
        }
    }
}
