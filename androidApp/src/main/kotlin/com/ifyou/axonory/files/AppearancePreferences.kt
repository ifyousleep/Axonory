package com.ifyou.axonory.files

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

internal enum class ThemeMode { SYSTEM, LIGHT, DARK }

internal enum class EditorTextScale(val spValue: Float) {
    COMPACT(15f),
    DEFAULT(17f),
    LARGE(20f),
}

internal data class AppearanceSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val editorScale: EditorTextScale = EditorTextScale.DEFAULT,
)

/** Reactive DataStore-backed appearance settings for theme, Material You dynamic colors, and editor font size. */
@Stable
internal class AppearancePreferences(private val dataStore: DataStore<Preferences>, private val scope: CoroutineScope) {
    constructor(context: Context, scope: CoroutineScope) : this(
        dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { context.noBackupFilesDir.resolve("appearance.preferences_pb") },
        ),
        scope = scope,
    )

    val settings: StateFlow<AppearanceSettings> = dataStore.data
        .catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }
        .map { prefs ->
            AppearanceSettings(
                theme = prefs[KEY_THEME]?.let { name -> ThemeMode.entries.find { it.name == name } } ?: ThemeMode.SYSTEM,
                dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
                editorScale = prefs[KEY_EDITOR_SCALE]?.let { name -> EditorTextScale.entries.find { it.name == name } }
                    ?: EditorTextScale.DEFAULT,
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, AppearanceSettings())

    private fun update(change: (MutablePreferences) -> Unit) {
        scope.launch {
            try {
                dataStore.edit { change(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Appearance edits are best effort. Keep displaying the last persisted settings.
            }
        }
    }

    fun setTheme(mode: ThemeMode) {
        update { it[KEY_THEME] = mode.name }
    }

    fun setDynamicColor(enabled: Boolean) {
        update { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    fun setEditorScale(scale: EditorTextScale) {
        update { it[KEY_EDITOR_SCALE] = scale.name }
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_EDITOR_SCALE = stringPreferencesKey("editor_scale")
    }
}
