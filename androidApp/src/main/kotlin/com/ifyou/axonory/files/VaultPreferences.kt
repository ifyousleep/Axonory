package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch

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
 * single-threaded IO scope. Calls block the invoking writer worker thread via a latch until the
 * initial load or DataStore edit completes durably, so this store must only be called off the main
 * thread. Read and write errors (including cancellation) are always propagated to callers, initial
 * read failures never turn into an empty first launch, and the cache is updated only after
 * DataStore commits durably to disk.
 */
internal class DataStoreVaultPreferences(private val dataStore: DataStore<Preferences>, private val scope: CoroutineScope) :
    VaultPreferences {
    constructor(context: Context, scope: CoroutineScope) : this(
        dataStore = PreferenceDataStoreFactory.create(
            migrations = listOf(SharedPreferencesMigration(context, "vault")),
            scope = scope,
            produceFile = { context.noBackupFilesDir.resolve("vault.preferences_pb") },
        ),
        scope = scope,
    )

    private class LoadAttempt(val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var values: Map<String, Any>? = null

        @Volatile var failure: Throwable? = null
    }

    private class WriteAttempt(val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var committed = false

        @Volatile var failure: Throwable? = null
    }

    private val stateLock = Any()

    @Volatile private var cache: Map<String, Any> = emptyMap()

    @Volatile private var isLoaded = false
    private var initialLoad: LoadAttempt? = null
    private var lastWriteJob: Job? = null

    init {
        initialLoad = startLoad()
    }

    private fun startLoad(): LoadAttempt {
        val pendingWrite = lastWriteJob
        val attempt = LoadAttempt()
        val job = scope.launch {
            try {
                // Ensure any interrupted prior write finishes or cancels before reading disk state.
                pendingWrite?.join()
                val initial = dataStore.data.first()
                val loaded = HashMap<String, Any>()
                for ((key, value) in initial.asMap()) {
                    loaded[key.name] = value
                }
                attempt.values = loaded
            } catch (e: CancellationException) {
                attempt.failure = e
                throw e
            } catch (t: Throwable) {
                attempt.failure = t
            }
        }
        job.invokeOnCompletion { cause ->
            if (attempt.failure == null && attempt.values == null) {
                attempt.failure = cause ?: CancellationException("Vault preferences load did not complete")
            }
            attempt.latch.countDown()
        }
        return attempt
    }

    private fun ensureLoaded() {
        check(android.os.Build.FINGERPRINT == "robolectric" || android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            "DataStoreVaultPreferences must only be called off the main thread"
        }
        if (isLoaded) return
        synchronized(stateLock) {
            if (isLoaded) return
            val attempt = initialLoad?.also { initialLoad = null } ?: startLoad()
            try {
                attempt.latch.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
            val failure = attempt.failure
            val values = attempt.values
            if (failure != null) throw failure
            if (values == null) {
                error("Vault preferences load did not complete")
            }
            cache = values
            isLoaded = true
        }
    }

    override fun all(): Map<String, Any?> {
        ensureLoaded()
        return HashMap(cache)
    }

    override fun getString(key: String): String? {
        ensureLoaded()
        return cache[key] as? String
    }

    override fun getBoolean(key: String): Boolean {
        ensureLoaded()
        return cache[key] as? Boolean ?: false
    }

    override fun update(block: MutableMap<String, Any?>.() -> Unit) {
        synchronized(stateLock) {
            ensureLoaded()
            val snapshot: MutableMap<String, Any?> = HashMap<String, Any?>(cache).apply(block)
            val nextCache = HashMap<String, Any>(snapshot.size)
            for ((key, value) in snapshot) {
                when (value) {
                    null -> Unit
                    is String, is Boolean -> nextCache[key] = value
                    else -> error("Unsupported vault preference type for key '$key': ${value::class}")
                }
            }
            // Snapshot is committed durably to disk before the in-memory cache is updated or update() returns.
            val attempt = WriteAttempt()
            val job = scope.launch {
                try {
                    dataStore.edit { mutable ->
                        mutable.clear()
                        for ((key, value) in nextCache) {
                            when (value) {
                                is String -> mutable[stringPreferencesKey(key)] = value
                                is Boolean -> mutable[booleanPreferencesKey(key)] = value
                            }
                        }
                    }
                    attempt.committed = true
                } catch (e: CancellationException) {
                    attempt.failure = e
                    throw e
                } catch (t: Throwable) {
                    attempt.failure = t
                }
            }
            lastWriteJob = job
            job.invokeOnCompletion { cause ->
                if (attempt.failure == null && !attempt.committed) {
                    attempt.failure = cause ?: CancellationException("Vault preferences write did not complete")
                }
                attempt.latch.countDown()
            }
            try {
                attempt.latch.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                job.cancel()
                isLoaded = false
                throw e
            }
            val failure = attempt.failure
            if (failure != null) throw failure
            if (!attempt.committed) {
                error("Vault preferences write did not complete")
            }
            cache = nextCache
        }
    }
}
