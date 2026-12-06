package io.github.opencircuit.app

import io.github.opencircuit.app.data.KeyValues

/**
 * The JVM stand-in for the app's SharedPreferences: a map that can also hold a value of the wrong
 * type ([putRaw]), the way a corrupt or hand-edited preferences file can. Reads follow the device
 * adapter's rule: a value of another type reads as absent. [failWrites] makes every write report
 * failure, as a full disk would.
 */
internal class InMemoryKeyValues : KeyValues {
    private val values = mutableMapOf<String, Any>()

    var failWrites = false

    /** Stores any value as-is, bypassing the typed writes. */
    fun putRaw(key: String, value: Any) {
        values[key] = value
    }

    fun raw(key: String): Any? = values[key]

    override fun string(key: String): String? = values[key] as? String

    override fun boolean(key: String): Boolean? = values[key] as? Boolean

    /** Writes to these keys report failure (and change nothing), as one failing write of several would. */
    var failKeys: Set<String> = emptySet()

    override fun putString(key: String, value: String): Boolean = write(key) { values[key] = value }

    override fun putBoolean(key: String, value: Boolean): Boolean = write(key) { values[key] = value }

    override fun putAll(strings: Map<String, String>, booleans: Map<String, Boolean>): Boolean {
        if (failWrites || (strings.keys + booleans.keys).any { it in failKeys }) return false
        values.putAll(strings)
        values.putAll(booleans)
        return true
    }

    override fun remove(key: String): Boolean = write(key) { values.remove(key) }

    private fun write(key: String, change: () -> Unit): Boolean {
        if (failWrites || key in failKeys) return false
        change()
        return true
    }
}
