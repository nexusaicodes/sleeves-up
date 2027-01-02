package com.checkin.app.testing

import com.checkin.app.platform.KeyValues
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** An in-memory key-value file: what a SharedPreferences file holds, with its change feed. */
class MemoryKeyValues : KeyValues {
    private val values = mutableMapOf<String, Any>()
    private val feed = MutableSharedFlow<String>(extraBufferCapacity = 64)

    override fun string(key: String): String? = values[key] as? String

    override fun long(key: String): Long? = values[key] as? Long

    @Suppress("UNCHECKED_CAST")
    override fun strings(key: String): Set<String>? = values[key] as? Set<String>

    override fun put(key: String, value: String?) = set(key, value)

    override fun putLong(key: String, value: Long?) = set(key, value)

    override fun putStrings(key: String, value: Set<String>?) = set(key, value?.toSet())

    override fun clear() {
        val keys = values.keys.toList()
        values.clear()
        keys.forEach { feed.tryEmit(it) }
    }

    override fun changes(): Flow<String> = feed

    private fun set(key: String, value: Any?) {
        if (value == null) values.remove(key) else values[key] = value
        feed.tryEmit(key)
    }
}
