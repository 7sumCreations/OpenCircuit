package io.github.opencircuit.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Closing the port drops its connection object whatever the release did: a failure other than the
 * revoked permission still propagates, but never leaves the dead object behind to be used again.
 */
class GattForgetTest {

    private val revoked: (Throwable) -> Boolean = { it is SecurityException }

    @Test
    fun theObjectIsForgottenAfterARelease() {
        val calls = mutableListOf<String>()
        releaseThenForget(release = { calls += "release" }, isBenign = revoked, forget = { calls += "forget" })
        assertEquals(listOf("release", "forget"), calls)
    }

    @Test
    fun aRevokedPermissionIsSwallowedAndTheObjectIsStillForgotten() {
        val calls = mutableListOf<String>()
        releaseThenForget(release = { throw SecurityException("revoked") }, isBenign = revoked, forget = { calls += "forget" })
        assertEquals(listOf("forget"), calls)
    }

    @Test
    fun anyOtherFailureEscapesButTheObjectIsStillForgotten() {
        val calls = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            releaseThenForget(release = { throw IllegalStateException("binder died") }, isBenign = revoked, forget = { calls += "forget" })
        }
        assertEquals(listOf("forget"), calls)
    }
}
