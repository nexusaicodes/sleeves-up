package com.checkin.app.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * One key-value store file, the seam the three stores of docs/target/app-data.md §8 (`settings`,
 * `onboarding`, `device`) are written over. Android's backup rules apply per file, so each store is
 * one file with one policy. Reads are synchronous: the record's open check reads `device_id` inside
 * Room's open callback.
 *
 * The target names DataStore; these files are SharedPreferences under the same names and keys,
 * which the backup rules treat alike. Moving the backend later changes only [prefsFile].
 */
interface KeyValues {
    fun string(key: String): String?

    fun long(key: String): Long?

    fun strings(key: String): Set<String>?

    /** Writes [value], or removes [key] when it is null. */
    fun put(key: String, value: String?)

    fun putLong(key: String, value: Long?)

    fun putStrings(key: String, value: Set<String>?)

    /** Removes every key. */
    fun clear()

    /** The keys written from now on, one at a time. */
    fun changes(): Flow<String>

    companion object {
        fun prefsFile(context: Context, name: String): KeyValues =
            PrefsKeyValues(context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE))
    }
}

/** [key]'s value now and after every change of it. */
fun <T> KeyValues.flowOf(key: String, read: KeyValues.(String) -> T): Flow<T> =
    changes().onStart { emit(key) }.conflate().map { read(key) }.distinctUntilChanged()

private class PrefsKeyValues(private val prefs: SharedPreferences) : KeyValues {
    override fun string(key: String): String? = prefs.getString(key, null)

    override fun long(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun strings(key: String): Set<String>? = prefs.getStringSet(key, null)?.toSet()

    override fun put(key: String, value: String?) = prefs.edit {
        if (value ==
            null
        ) {
            remove(key)
        } else {
            putString(key, value)
        }
    }

    override fun putLong(key: String, value: Long?) = prefs.edit {
        if (value ==
            null
        ) {
            remove(key)
        } else {
            putLong(key, value)
        }
    }

    override fun putStrings(key: String, value: Set<String>?) =
        prefs.edit { if (value == null) remove(key) else putStringSet(key, value) }

    override fun clear() = prefs.edit { clear() }

    override fun changes(): Flow<String> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> key?.let { trySend(it) } }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
