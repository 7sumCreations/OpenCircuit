package io.github.opencircuit.ble

/**
 * Ends a GATT connection the way Android needs it: ask for the disconnect first, then release the
 * object. Releasing alone drops the app's handle but can leave the radio link up, so the ring
 * stays connected after the app shows Idle. [close] runs even when [disconnect] throws (the
 * exception then propagates), so the object is never leaked.
 */
/**
 * Runs [release], then always [forget] (dropping the connection object), even when the release
 * throws: a failure [isBenign] calls expected (a revoked permission) is swallowed, any other
 * propagates after the object is dropped.
 */
internal inline fun releaseThenForget(release: () -> Unit, isBenign: (Throwable) -> Boolean, forget: () -> Unit) {
    try {
        release()
    } catch (e: Throwable) {
        if (!isBenign(e)) throw e
    } finally {
        forget()
    }
}

internal inline fun releaseGatt(disconnect: () -> Unit, close: () -> Unit) {
    try {
        disconnect()
    } finally {
        close()
    }
}
