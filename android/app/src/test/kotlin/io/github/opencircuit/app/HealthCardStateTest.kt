package io.github.opencircuit.app

import io.github.opencircuit.app.health.HealthAccess
import io.github.opencircuit.app.health.HealthAccessMemory
import io.github.opencircuit.app.health.HealthAccessState
import io.github.opencircuit.app.health.HealthCardAction
import io.github.opencircuit.app.health.HealthCardInput
import io.github.opencircuit.app.health.HealthCardPresenter
import io.github.opencircuit.app.health.HealthCardSources
import io.github.opencircuit.app.data.PrefsAppPrefs
import io.github.opencircuit.app.health.HealthFlushState
import io.github.opencircuit.app.health.HealthSwitch
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsViewModel
import io.github.opencircuit.health.FakeHealthConnect
import io.github.opencircuit.health.FlushResult
import io.github.opencircuit.health.HealthConnectPort
import io.github.opencircuit.health.HealthPermission
import io.github.opencircuit.health.HealthSdkStatus
import io.github.opencircuit.health.RecordType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Settings tab's Health Connect card, from what Health Connect says (available, which WRITE
 * permissions are granted) and what the writes did. Copy as in the mockup. The partial (amber)
 * and write-failed (amber) states are `HealthCardAmberTest`'s.
 */
class HealthCardStateTest {

    private val now = Instant.parse("2026-10-16T12:00:00Z")
    private val all = HealthPermission.entries.toSet()

    private fun card(access: HealthAccessState, flush: HealthFlushState = HealthFlushState()) =
        HealthCardPresenter.present(HealthCardInput(access, flush, now))

    @Test
    fun nothingGrantedIsNotConnectedWithTheConnectButton() {
        val ui = card(HealthAccessState(available = true, granted = emptySet()))

        assertEquals("Not connected", ui.headline)
        assertEquals("Writes your ring data to Health Connect on this phone. Nothing leaves the phone.", ui.body)
        assertEquals("Connect Health Connect", ui.button)
        assertEquals(HealthCardAction.CONNECT, ui.action)
        assertTrue(ui.buttonEnabled)
        assertEquals(emptyList(), ui.rows)
    }

    @Test
    fun beforeHealthConnectWasAskedTheCardOffersToConnect() {
        val ui = card(HealthAccessState(available = null))

        assertEquals("Not connected", ui.headline)
        assertEquals(HealthCardAction.CONNECT, ui.action)
    }

    @Test
    fun anUnavailableHealthConnectSaysWhyAndShowsNoButton() {
        val ui = card(HealthAccessState(available = false, granted = all))

        assertEquals("Health Connect isn't available here", ui.headline)
        assertNull(ui.button)
        assertNull(ui.action)
        val body = ui.body.orEmpty()
        assertTrue("this profile" in body, body)
        assertTrue("private space" in body, body)
        assertTrue("Your readings stay safe in this app either way." in body, body)
    }

    @Test
    fun noShownButtonIsEverDead() {
        for (available in listOf(null, true, false)) for (asked in listOf(false, true))
            for (granted in listOf(emptySet(), setOf(HealthPermission.HEART_RATE), all)) {
                val ui = card(HealthAccessState(available = available, granted = granted, asked = asked))
                val label = "available=$available asked=$asked granted=$granted"
                assertTrue(ui.button == null || (ui.buttonEnabled && ui.action != null), label)
            }
    }

    @Test
    fun grantedIsConnectedWithTheLastWriteAndWriteNow() {
        val last = FlushResult(finishedAt = now.minusSeconds(20), written = mapOf(RecordType.HEART_RATE to 4_312))
        val ui = card(HealthAccessState(available = true, granted = all), HealthFlushState(last = last))

        assertEquals("Connected", ui.headline)
        assertEquals(listOf("Last written" to "just now", "Written this sync" to "4,312 records"), ui.rows)
        assertEquals("Write to Health Connect now", ui.button)
        assertEquals(HealthCardAction.WRITE_NOW, ui.action)
        assertTrue(ui.buttonEnabled)
    }

    @Test
    fun connectedBeforeAnyWriteAndWhileOneRuns() {
        val before = card(HealthAccessState(available = true, granted = setOf(HealthPermission.HEART_RATE)))
        assertEquals("Connected", before.headline)
        assertEquals(listOf("Last written" to "Not yet"), before.rows)

        val running = card(
            HealthAccessState(available = true, granted = all),
            HealthFlushState(running = true, last = FlushResult(finishedAt = now.minusSeconds(3 * 3600), written = mapOf(RecordType.HEART_RATE to 1))),
        )
        assertEquals(listOf("Last written" to "3 h ago", "Written this sync" to "1 record"), running.rows)
        assertEquals("Writing…", running.button)
        assertFalse(running.buttonEnabled)
    }

    private object NoMemory : HealthAccessMemory {
        override suspend fun asked(): Boolean = false
        override suspend fun markAsked() = Unit
        override suspend fun failures(): Map<RecordType, Instant> = emptyMap()
    }

    @Test
    fun theAccessIsReadFromHealthConnectAndAFailedReadKeepsWhatWasKnown() = runTest {
        val hc = FakeHealthConnect({ now })
        val logs = mutableListOf<String>()
        val access = HealthAccess(hc, NoMemory, backgroundScope, log = { logs += it }, enabled = { true })
        assertEquals(HealthAccessState(available = null, granted = emptySet()), access.state.value)

        access.refresh()
        runCurrent()
        assertEquals(HealthAccessState(available = true, granted = emptySet(), skinTemperatureSupported = true), access.state.value)

        hc.grant(HealthPermission.HEART_RATE, HealthPermission.SLEEP)
        access.refresh()
        runCurrent()
        assertEquals(setOf(HealthPermission.HEART_RATE, HealthPermission.SLEEP), access.state.value.granted)

        hc.status = HealthSdkStatus.UNAVAILABLE
        access.refresh()
        runCurrent()
        assertEquals(HealthAccessState(available = false, granted = emptySet()), access.state.value)

        val broken = object : HealthConnectPort by hc {
            override suspend fun grantedWrites(): Set<HealthPermission> = throw IllegalStateException("binder died")
        }
        hc.status = HealthSdkStatus.AVAILABLE
        val failing = HealthAccess(broken, NoMemory, backgroundScope, log = { logs += it }, enabled = { true })
        failing.refresh()
        runCurrent()
        assertEquals(HealthAccessState(available = null, granted = emptySet()), failing.state.value)
        assertTrue(logs.any { "IllegalStateException" in it })
    }

    /** The card follows its sources on the Settings tab, where it lives (while "Send to Health Connect" is ON). */
    @Test
    fun theSettingsTabShowsTheCardAndWriteNowAsksForAWrite() = runTest {
        val access = MutableStateFlow(HealthAccessState(available = true, granted = all))
        val flush = MutableStateFlow(HealthFlushState())
        var writes = 0
        val values = InMemoryKeyValues().apply { putRaw("health.write.enabled.v1", true) }
        val vm = SettingsViewModel(
            switch = HealthSwitch(PrefsAppPrefs(values), log = {}),
            health = HealthCardSources(access, flush, writeNow = { writes++ }),
            scope = backgroundScope,
            wallClock = { now },
            clockTicks = flowOf(Unit),
        )
        runCurrent()
        assertEquals("Connected", vm.uiState.value.healthCard?.headline)

        vm.onAction(SettingsAction.WriteHealthNow)
        assertEquals(1, writes)

        flush.value = HealthFlushState(last = FlushResult(finishedAt = now, written = mapOf(RecordType.HEART_RATE to 2)))
        access.value = HealthAccessState(available = true, granted = emptySet())
        runCurrent()
        assertEquals("Not connected", vm.uiState.value.healthCard?.headline)
    }
}
