package com.ifyou.axonory.files

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class AppearancePreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun store(scope: CoroutineScope) = FaultyDataStore(
        PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("appearance.preferences_pb") },
    )

    @Test fun cancelledEditCancelsTheWriter() = runTest {
        val store = store(backgroundScope)
        val prefs = AppearancePreferences(store, backgroundScope)
        val entered = CompletableDeferred<Job>()
        val pending = CompletableDeferred<Unit>()
        store.onWriteEnter = {
            entered.complete(checkNotNull(currentCoroutineContext()[Job]))
            pending.await()
        }
        prefs.setTheme(ThemeMode.DARK)
        val writer = entered.await()
        assertTrue(writer.isActive)
        // Cancel only the awaited operation. Cancelling the parent would mask a swallowed exception.
        pending.cancel()
        writer.join()
        assertTrue(writer.isCancelled)
    }

    @Test fun failedEditsKeepThePersistedTheme() = runTest {
        val store = store(backgroundScope)
        val prefs = AppearancePreferences(store, backgroundScope)
        prefs.setTheme(ThemeMode.DARK)
        prefs.settings.first { it.theme == ThemeMode.DARK }
        val theme = stringPreferencesKey("theme_mode")
        assertEquals(ThemeMode.DARK.name, store.data.first()[theme])

        for (failure in listOf(IOException("disk full"), IllegalStateException("store unavailable"))) {
            val entered = CompletableDeferred<Job>()
            store.onWriteEnter = { entered.complete(checkNotNull(currentCoroutineContext()[Job])) }
            store.writeFailure = failure
            prefs.setTheme(ThemeMode.LIGHT)
            val writer = entered.await()
            writer.join()
            assertFalse(writer.isCancelled)
            assertEquals(ThemeMode.DARK.name, store.data.first()[theme])
            assertEquals(ThemeMode.DARK, prefs.settings.value.theme)
        }
    }

    @Suppress("InjectDispatcher") // exercises real DataStore disk IO and corruption recovery
    @Test
    fun persistsSettingsAndRecoversFromCorruption() = runBlocking {
        val file = folder.newFile("appearance.preferences_pb")
        file.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x7F.toByte())) // corrupted protobuf

        val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file },
            )
            val prefs = AppearancePreferences(dataStore, scope)
            assertEquals(ThemeMode.SYSTEM, prefs.settings.value.theme)
            assertFalse(prefs.settings.value.dynamicColor)
            assertEquals(EditorTextScale.DEFAULT, prefs.settings.value.editorScale)

            prefs.setTheme(ThemeMode.DARK)
            prefs.setDynamicColor(true)
            prefs.setEditorScale(EditorTextScale.LARGE)
            val updated = kotlinx.coroutines.withTimeout(5_000) {
                prefs.settings.first { it.theme == ThemeMode.DARK && it.dynamicColor && it.editorScale == EditorTextScale.LARGE }
            }
            assertEquals(ThemeMode.DARK, updated.theme)
            assertTrue(updated.dynamicColor)
            assertEquals(EditorTextScale.LARGE, updated.editorScale)
        } finally {
            scope.cancel()
        }
    }
}
