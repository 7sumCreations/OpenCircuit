package io.github.opencircuit.ble

/**
 * Ends a GATT connection the way Android needs it: ask for the disconnect first, then release the
 * object. Releasing alone drops the app's handle but can leave the radio link up, so the ring
 * stays connected after the app shows Idle. [close] runs even when [disconnect] throws (the
 * exception then propagates), so the object is never leaked.
 */
internal inline fun releaseGatt(disconnect: () -> Unit, close: () -> Unit) {
    try {
        disconnect()
    } finally {
        close()
    }
}
