package io.github.opencircuit.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Releasing a connection object does not end the radio link on Android: the link can outlive the
 * app's Idle state unless the disconnect is asked for first. [releaseGatt] fixes the order.
 */
class GattReleaseOrderTest {

    @Test
    fun disconnectIsAskedForBeforeTheConnectionIsReleased() {
        val calls = mutableListOf<String>()
        releaseGatt(disconnect = { calls += "disconnect" }, close = { calls += "close" })
        assertEquals(listOf("disconnect", "close"), calls)
    }

    @Test
    fun theConnectionIsStillReleasedWhenTheDisconnectThrows() {
        val calls = mutableListOf<String>()
        assertFailsWith<SecurityException> {
            releaseGatt(disconnect = { throw SecurityException("revoked") }, close = { calls += "close" })
        }
        assertEquals(listOf("close"), calls)
    }
}
