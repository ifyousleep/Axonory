package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Test decorator that injects read/write failures or pauses inside updateData. */
internal class FaultyDataStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
    @Volatile var readFailure: Throwable? = null

    @Volatile var writeFailure: Throwable? = null

    @Volatile var onWriteEnter: (suspend () -> Unit)? = null

    override val data: Flow<Preferences> = flow {
        readFailure?.let { throw it }
        delegate.data.collect { emit(it) }
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        onWriteEnter?.invoke()
        writeFailure?.let { throw it }
        return delegate.updateData(transform)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun shutdown(scope: CoroutineScope) {
        runBlocking { scope.coroutineContext[Job]?.cancelAndJoin() }
    }

    @Test fun persistsUpdatesInOrderAndReloads() {
        val file = folder.newFile("vault.preferences_pb").also { it.delete() }
        val scope = newScope()
        val reloadScope = newScope()
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
            val prefs = DataStoreVaultPreferences(dataStore, scope)

            assertNull(prefs.getString("working"))
            assertFalse(prefs.getBoolean("demo"))

            prefs.update {
                put("working", "id-1")
                put("demo", false)
                put("folder.id-1", "encoded")
            }
            prefs.update {
                put("working", "id-2")
                remove("folder.id-1")
            }
            assertEquals("id-2", prefs.getString("working"))
            assertNull(prefs.getString("folder.id-1"))
            scope.cancel()

            val reloadedStore = PreferenceDataStoreFactory.create(scope = reloadScope) { file }
            val reloaded = DataStoreVaultPreferences(reloadedStore, reloadScope)
            assertEquals("id-2", reloaded.getString("working"))
            assertFalse(reloaded.getBoolean("demo"))
            assertNull(reloaded.getString("folder.id-1"))
        } finally {
            scope.cancel()
            reloadScope.cancel()
        }
    }

    @Test fun selectedFolderSurvivesInstantTermination() {
        val file = folder.newFile("instant_kill.preferences_pb").also { it.delete() }
        val firstScope = newScope()
        val secondScope = newScope()
        try {
            val firstStore = PreferenceDataStoreFactory.create(scope = firstScope) { file }
            val firstPrefs = DataStoreVaultPreferences(firstStore, firstScope)
            firstPrefs.update {
                put("working", "vault-uuid-42")
                put("folder.vault-uuid-42", "content://tree|My Notes")
                put("demo", false)
            }
            // Simulate immediate process termination right after update() returns — no sleep or delay.
            firstScope.cancel()

            val secondStore = PreferenceDataStoreFactory.create(scope = secondScope) { file }
            val secondPrefs = DataStoreVaultPreferences(secondStore, secondScope)
            assertEquals("vault-uuid-42", secondPrefs.getString("working"))
            assertEquals("content://tree|My Notes", secondPrefs.getString("folder.vault-uuid-42"))
            assertFalse(secondPrefs.getBoolean("demo"))
        } finally {
            firstScope.cancel()
            secondScope.cancel()
        }
    }

    @Test fun migratesLegacySharedPreferences() {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("vault", Context.MODE_PRIVATE).edit()
            .putString("working", "legacy-id")
            .putBoolean("demo", true)
            .commit()

        val scope = newScope()
        try {
            val prefs = DataStoreVaultPreferences(context, scope)
            assertEquals("legacy-id", prefs.getString("working"))
            assertTrue(prefs.getBoolean("demo"))
        } finally {
            scope.cancel()
            shutdown(scope)
        }
    }

    @Test fun writeFailureDoesNotMutateCacheAndPropagatesError() {
        val file = folder.newFile("write_failure.preferences_pb").also { it.delete() }
        val scope = newScope()
        val reloadScope = newScope()
        try {
            val delegate = PreferenceDataStoreFactory.create(scope = scope) { file }
            val faulty = FaultyDataStore(delegate)
            val prefs = DataStoreVaultPreferences(faulty, scope)
            prefs.update {
                put("working", "vault-a")
                put("folder.vault-a", "tree-a\nvault-a")
                put("demo", false)
            }

            val boom = IOException("disk full")
            faulty.writeFailure = boom
            try {
                prefs.update {
                    put("working", "vault-b")
                    put("folder.vault-b", "tree-b\nvault-b")
                }
                fail("Expected IOException from failed write")
            } catch (e: IOException) {
                assertSame(boom, e)
            }

            assertEquals("vault-a", prefs.getString("working"))
            assertEquals("tree-a\nvault-a", prefs.getString("folder.vault-a"))
            assertNull(prefs.getString("folder.vault-b"))

            // Confirm underlying DataStore state matches cache before retry.
            val beforeRetry = runBlocking { delegate.data.first() }
            assertEquals("vault-a", beforeRetry[stringPreferencesKey("working")])
            assertNull(beforeRetry[stringPreferencesKey("folder.vault-b")])

            // Clearing the fault lets a retry commit durably.
            faulty.writeFailure = null
            prefs.update {
                put("working", "vault-b")
                put("folder.vault-b", "tree-b\nvault-b")
            }
            assertEquals("vault-b", prefs.getString("working"))
            assertEquals("tree-b\nvault-b", prefs.getString("folder.vault-b"))
            scope.cancel()
            shutdown(scope)
            val reloaded = DataStoreVaultPreferences(
                PreferenceDataStoreFactory.create(scope = reloadScope) { file },
                reloadScope,
            )
            assertEquals("vault-b", reloaded.getString("working"))
            assertEquals("tree-b\nvault-b", reloaded.getString("folder.vault-b"))
        } finally {
            scope.cancel()
            reloadScope.cancel()
        }
    }

    @Test fun cancelledScopeFailsWriteWithoutMutatingCache() {
        val file = folder.newFile("cancelled_write.preferences_pb").also { it.delete() }
        val scope = newScope()
        val reloadScope = newScope()
        try {
            val prefs = DataStoreVaultPreferences(PreferenceDataStoreFactory.create(scope = scope) { file }, scope)
            prefs.update { put("working", "vault-a") }

            scope.cancel()
            try {
                prefs.update { put("working", "vault-b") }
                fail("Expected CancellationException when scope is cancelled")
            } catch (_: CancellationException) {
                // Expected.
            }

            assertEquals("vault-a", prefs.getString("working"))
            val reloaded = DataStoreVaultPreferences(
                PreferenceDataStoreFactory.create(scope = reloadScope) { file },
                reloadScope,
            )
            assertEquals("vault-a", reloaded.getString("working"))
        } finally {
            scope.cancel()
            reloadScope.cancel()
        }
    }

    @Test fun midWriteCancellationFailsWithoutMutatingCache() {
        val file = folder.newFile("mid_write_cancel.preferences_pb").also { it.delete() }
        val scope = newScope()
        val reloadScope = newScope()
        try {
            val faulty = FaultyDataStore(PreferenceDataStoreFactory.create(scope = scope) { file })
            val prefs = DataStoreVaultPreferences(faulty, scope)
            prefs.update { put("working", "vault-a") }

            val entered = CountDownLatch(1)
            val gate = CompletableDeferred<Unit>()
            faulty.onWriteEnter = {
                entered.countDown()
                gate.await()
            }

            val canceller = Executors.newSingleThreadExecutor()
            val cancellerError = AtomicReference<Throwable?>(null)
            try {
                canceller.execute {
                    try {
                        assertTrue("Timed out waiting for write to start", entered.await(5, TimeUnit.SECONDS))
                        scope.cancel()
                    } catch (t: Throwable) {
                        cancellerError.set(t)
                        gate.cancel()
                    }
                }
                try {
                    prefs.update { put("working", "vault-b") }
                    fail("Expected CancellationException during in-flight write")
                } catch (_: CancellationException) {
                    // Expected.
                }
                cancellerError.get()?.let { throw it }
            } finally {
                canceller.shutdownNow()
            }

            assertEquals("vault-a", prefs.getString("working"))
            shutdown(scope)
            val reloaded = DataStoreVaultPreferences(
                PreferenceDataStoreFactory.create(scope = reloadScope) { file },
                reloadScope,
            )
            assertEquals("vault-a", reloaded.getString("working"))
        } finally {
            scope.cancel()
            reloadScope.cancel()
        }
    }

    @Test fun initialReadFailurePropagatesAndDoesNotLookLikeFirstLaunch() {
        val file = folder.newFile("read_failure.preferences_pb").also { it.delete() }
        val seedScope = newScope()
        val scope = newScope()
        try {
            val seed = DataStoreVaultPreferences(PreferenceDataStoreFactory.create(scope = seedScope) { file }, seedScope)
            seed.update {
                put("working", "vault-a")
                put("demo", true)
            }
            seedScope.cancel()

            val boom = IOException("disk read error")
            val faulty = FaultyDataStore(PreferenceDataStoreFactory.create(scope = scope) { file }).apply {
                readFailure = boom
            }
            val prefs = DataStoreVaultPreferences(faulty, scope)

            val calls = listOf<() -> Unit>(
                { prefs.all() },
                { prefs.getString("working") },
                { prefs.getBoolean("demo") },
                { prefs.update { put("working", "vault-b") } },
            )
            for (call in calls) {
                try {
                    call()
                    fail("Expected IOException on initial read failure")
                } catch (e: IOException) {
                    assertSame(boom, e)
                }
            }

            // Transient read error must be retriable and recover the real persisted state.
            faulty.readFailure = null
            assertEquals("vault-a", prefs.getString("working"))
            assertTrue(prefs.getBoolean("demo"))
        } finally {
            seedScope.cancel()
            scope.cancel()
        }
    }

    @Test fun initialLoadCancellationThrowsExplicitly() {
        val file = folder.newFile("cancelled_load.preferences_pb").also { it.delete() }
        val scope = newScope()
        scope.cancel()
        val prefs = DataStoreVaultPreferences(PreferenceDataStoreFactory.create(scope = scope) { file }, scope)
        try {
            prefs.getString("working")
            fail("Expected CancellationException when initial load scope is cancelled")
        } catch (_: CancellationException) {
            // Expected.
        }
    }

    @Test fun rapidUpdatesPreserveOrderAndRecoverAfterFailure() {
        val file = folder.newFile("rapid_updates.preferences_pb").also { it.delete() }
        val scope = newScope()
        val reloadScope = newScope()
        try {
            val faulty = FaultyDataStore(PreferenceDataStoreFactory.create(scope = scope) { file })
            val prefs = DataStoreVaultPreferences(faulty, scope)

            // Sequential rapid updates with an injected failure in the middle.
            for (i in 1..25) {
                if (i == 13) {
                    faulty.writeFailure = IOException("transient failure")
                    try {
                        prefs.update {
                            put("working", "failed-13")
                            put("failed_flag", true)
                        }
                        fail("Expected IOException on step 13")
                    } catch (_: IOException) {
                        // Expected.
                    }
                    assertEquals("step-12", prefs.getString("working"))
                    assertFalse(prefs.getBoolean("failed_flag"))
                    faulty.writeFailure = null
                } else {
                    prefs.update {
                        put("working", "step-$i")
                        put("step.$i", "ok")
                    }
                }
            }
            assertEquals("step-25", prefs.getString("working"))
            assertNull(prefs.getString("step.13"))
            assertFalse(prefs.getBoolean("failed_flag"))

            // Concurrent rapid updates serialized cleanly without losing entries.
            val threads = 6
            val perThread = 5
            val pool = Executors.newFixedThreadPool(threads)
            val startGate = CountDownLatch(1)
            val done = CountDownLatch(threads)
            val errors = AtomicInteger(0)
            try {
                repeat(threads) { t ->
                    pool.execute {
                        try {
                            startGate.await()
                            repeat(perThread) { i ->
                                prefs.update {
                                    put("c.$t.$i", "$t-$i")
                                    put("working", "concurrent-$t-$i")
                                }
                            }
                        } catch (_: Throwable) {
                            errors.incrementAndGet()
                        } finally {
                            done.countDown()
                        }
                    }
                }
                startGate.countDown()
                assertTrue(done.await(15, TimeUnit.SECONDS))
                assertEquals(0, errors.get())
            } finally {
                pool.shutdownNow()
            }

            val lastInMemory = prefs.getString("working")
            assertTrue(lastInMemory!!.startsWith("concurrent-"))
            scope.cancel()
            shutdown(scope)
            val reloaded = DataStoreVaultPreferences(
                PreferenceDataStoreFactory.create(scope = reloadScope) { file },
                reloadScope,
            )
            assertEquals(lastInMemory, reloaded.getString("working"))
            assertFalse(reloaded.getBoolean("failed_flag"))
            for (t in 0 until threads) {
                for (i in 0 until perThread) {
                    assertEquals("$t-$i", reloaded.getString("c.$t.$i"))
                }
            }
        } finally {
            scope.cancel()
            reloadScope.cancel()
        }
    }
}
