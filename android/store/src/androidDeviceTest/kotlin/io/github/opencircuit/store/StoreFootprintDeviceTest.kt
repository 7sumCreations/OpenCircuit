package io.github.opencircuit.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

/**
 * The Storage line's counts on a real Android runtime, over a real database file: the read the
 * in-memory tests cannot vouch for. Runs on an emulator with `:store:connectedAndroidDeviceTest`;
 * touches only its own database file, deleted before and after.
 */
@RunWith(AndroidJUnit4::class)
class StoreFootprintDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "store-footprint-device-test.db"
    private val now = Instant.parse("2026-10-21T09:00:00Z")

    @Before
    fun removeLeftover() {
        context.deleteDatabase(name)
    }

    @After
    fun removeOwnDatabase() {
        context.deleteDatabase(name)
    }

    @Test
    fun anEmptyFileBackedStoreIsCounted() = runBlocking {
        val db = StoreFactory.open(context, name)
        try {
            val footprint = StoreFootprints(db).read()
            assertEquals(0L, footprint.rowsPerTable["stored_sample"])
            assertNull(footprint.firstSample)
        } finally {
            db.close()
        }
    }

    @Test
    fun aFileBackedStoreWithReadingsIsCounted() = runBlocking {
        val db = StoreFactory.open(context, name)
        try {
            val first = Instant.parse("2026-03-02T04:00:00Z")
            LocalStore(db).ingest(
                listOf(
                    QuantitySample(MetricKind.HEART_RATE, first, value = 58.0),
                    QuantitySample(MetricKind.SPO2, now, value = 0.97),
                ),
                now, ZoneOffset.UTC,
            )
            val footprint = StoreFootprints(db).read()
            assertEquals(2L, footprint.rowsPerTable["stored_sample"])
            assertEquals(first, footprint.firstSample)
            assertEquals(now, footprint.lastSample)
        } finally {
            db.close()
        }
    }
}
