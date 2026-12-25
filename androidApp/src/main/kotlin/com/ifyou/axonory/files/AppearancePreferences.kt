package com.ifyou.axonory.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
internal class AppearancePreferences(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    constructor(context: Context) : this(
        dataStore = PreferenceDataStoreFactory.create(
            produceFile = { context.noBackupFilesDir.resolve("appearance.preferences_pb") },
        ),
    )

    val settings: StateFlow<AppearanceSettings> = dataStore.data
        .map { prefs ->
            AppearanceSettings(
                theme = prefs[KEY_THEME]?.let { name -> ThemeMode.entries.find { it.name == name } } ?: ThemeMode.SYSTEM,
                dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
                editorScale = prefs[KEY_EDITOR_SCALE]?.let { name -> EditorTextScale.entries.find { it.name == name } }
                    ?: EditorTextScale.DEFAULT,
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, AppearanceSettings())

    fun setTheme(mode: ThemeMode) {
        scope.launch { dataStore.edit { it[KEY_THEME] = mode.name } }
    }

    fun setDynamicColor(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_DYNAMIC_COLOR] = enabled } }
    }

    fun setEditorScale(scale: EditorTextScale) {
        scope.launch { dataStore.edit { it[KEY_EDITOR_SCALE] = scale.name } }
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_EDITOR_SCALE = stringPreferencesKey("editor_scale")
    }
}
