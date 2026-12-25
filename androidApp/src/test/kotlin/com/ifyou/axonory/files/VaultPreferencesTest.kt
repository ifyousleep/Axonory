package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun persistsUpdatesInOrderAndReloads() {
        val file = folder.newFile("vault.preferences_pb").also { it.delete() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val reloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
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
        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val secondScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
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

        val prefs = DataStoreVaultPreferences(context)
        assertEquals("legacy-id", prefs.getString("working"))
        assertTrue(prefs.getBoolean("demo"))
    }
}
