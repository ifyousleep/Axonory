package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Key-value store for vault metadata (active vault and folder links). Accessed on the writer worker. */
internal interface VaultPreferences {
    fun all(): Map<String, Any?>
    fun getString(key: String): String?
    fun getBoolean(key: String): Boolean
    fun update(block: MutableMap<String, Any?>.() -> Unit)
}

/** Preferences DataStore implementation with one-time migration from legacy SharedPreferences ("vault"). */
internal class DataStoreVaultPreferences(context: Context) : VaultPreferences {
    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        migrations = listOf(SharedPreferencesMigration(context, "vault")),
        produceFile = { context.noBackupFilesDir.resolve("vault.preferences_pb") },
    )

    override fun all(): Map<String, Any?> = runBlocking {
        dataStore.data.first().asMap().mapKeys { it.key.name }
    }

    override fun getString(key: String): String? = runBlocking {
        dataStore.data.first()[stringPreferencesKey(key)]
    }

    override fun getBoolean(key: String): Boolean = runBlocking {
        dataStore.data.first()[booleanPreferencesKey(key)] ?: false
    }

    override fun update(block: MutableMap<String, Any?>.() -> Unit) {
        runBlocking {
            dataStore.edit { mutable ->
                val snapshot: MutableMap<String, Any?> = mutable.asMap().mapKeys { it.key.name }.toMutableMap()
                snapshot.apply(block)
                val removed = mutable.asMap().keys.filter { it.name !in snapshot }
                for (key in removed) mutable.remove(key)
                for ((key, value) in snapshot) {
                    when (value) {
                        null -> {
                            mutable.remove(stringPreferencesKey(key))
                            mutable.remove(booleanPreferencesKey(key))
                        }
                        is String -> mutable[stringPreferencesKey(key)] = value
                        is Boolean -> mutable[booleanPreferencesKey(key)] = value
                        else -> error("Unsupported vault preference type for key '$key': ${value::class}")
                    }
                }
            }
        }
    }
}
