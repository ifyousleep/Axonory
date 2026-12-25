package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Key-value store for vault metadata (active vault and folder links). Accessed on the writer worker. */
internal interface VaultPreferences {
    fun all(): Map<String, Any?>
    fun getString(key: String): String?
    fun getBoolean(key: String): Boolean
    fun update(block: MutableMap<String, Any?>.() -> Unit)
}

/**
 * Preferences DataStore implementation with one-time migration from legacy SharedPreferences ("vault").
 *
 * Uses an in-memory cache warmed asynchronously on creation and serialized writes on a dedicated
 * single-threaded IO scope. Each [update] waits on a latch for DataStore to commit to disk before
 * returning so callers on the writer worker never call `runBlocking` and instant process termination
 * cannot lose a selected vault or folder link.
 */
internal class DataStoreVaultPreferences(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
) : VaultPreferences {
    constructor(context: Context) : this(
        dataStore = PreferenceDataStoreFactory.create(
            migrations = listOf(SharedPreferencesMigration(context, "vault")),
            produceFile = { context.noBackupFilesDir.resolve("vault.preferences_pb") },
        ),
    )

    private val cache = ConcurrentHashMap<String, Any>()
    private val loaded = CountDownLatch(1)
    private val writeLock = Any()

    init {
        val job = scope.launch {
            val initial = dataStore.data.first()
            for ((key, value) in initial.asMap()) {
                cache[key.name] = value
            }
        }
        job.invokeOnCompletion { loaded.countDown() }
    }

    private fun awaitLoaded() {
        if (loaded.count > 0L) loaded.await()
    }

    override fun all(): Map<String, Any?> {
        awaitLoaded()
        return HashMap(cache)
    }

    override fun getString(key: String): String? {
        awaitLoaded()
        return cache[key] as? String
    }

    override fun getBoolean(key: String): Boolean {
        awaitLoaded()
        return cache[key] as? Boolean ?: false
    }

    override fun update(block: MutableMap<String, Any?>.() -> Unit) {
        synchronized(writeLock) {
            awaitLoaded()
            val snapshot: MutableMap<String, Any?> = HashMap<String, Any?>().apply {
                putAll(cache)
                block()
            }
            cache.clear()
            for ((key, value) in snapshot) {
                if (value != null) cache[key] = value
            }
            // Snapshot is immutable per write and committed durably to disk before update() returns.
            val toPersist = HashMap(snapshot)
            val persisted = CountDownLatch(1)
            val job = scope.launch {
                dataStore.edit { mutable ->
                    val removed = mutable.asMap().keys.filter { it.name !in toPersist || toPersist[it.name] == null }
                    for (key in removed) mutable.remove(key)
                    for ((key, value) in toPersist) {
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
            job.invokeOnCompletion { persisted.countDown() }
            persisted.await()
        }
    }
}
