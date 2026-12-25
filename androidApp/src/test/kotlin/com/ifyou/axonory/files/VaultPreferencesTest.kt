package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun persistsUpdatesInOrderAndReloads() = runTest {
        val file = folder.newFile("vault.preferences_pb").also { it.delete() }
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        val prefs = DataStoreVaultPreferences(dataStore, scope)

        advanceUntilIdle()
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

        advanceUntilIdle()

        val reloaded = DataStoreVaultPreferences(dataStore, scope)
        advanceUntilIdle()
        assertEquals("id-2", reloaded.getString("working"))
        assertFalse(reloaded.getBoolean("demo"))
        assertNull(reloaded.getString("folder.id-1"))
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
