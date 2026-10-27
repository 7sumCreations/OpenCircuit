package io.github.opencircuit.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.opencircuit.app.details.StorageSource
import io.github.opencircuit.app.details.storeFileBytes
import io.github.opencircuit.ringkit.MetricKind
import io.github.opencircuit.ringkit.QuantitySample
import io.github.opencircuit.store.LocalStore
import io.github.opencircuit.store.StoreFactory
import io.github.opencircuit.store.open
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset

/**
 * The Storage line's source on a real Android runtime over a real database file, as the app wires
 * it: opened with a `Context`, the file's size read from its real path, no write after the line
 * starts watching. Touches only its own database file, deleted before and after.
 */
@RunWith(AndroidJUnit4::class)
class StorageSourceDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "storage-source-device-test.db"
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
    fun aQuietFileBackedStoreProducesAReportWithoutAnyLaterWrite() = runBlocking {
        val db = StoreFactory.open(context, name)
        try {
            LocalStore(db).ingest(listOf(QuantitySample(MetricKind.HEART_RATE, now, value = 58.0)), now, ZoneOffset.UTC)
            val file = context.getDatabasePath(name)
            val logs = mutableListOf<String>()
            val source = StorageSource({ db }, fileBytes = { storeFileBytes(file) }, log = { logs += it })

            val report = withTimeout(10_000) { source.reports().first() }

            assertEquals("log: $logs", 1L, report.footprint.rowsPerTable["stored_sample"])
        } finally {
            db.close()
        }
    }
}
