package com.ifyou.axonory.files

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearancePreferencesTest {
    @get:Rule val folder = TemporaryFolder()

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
