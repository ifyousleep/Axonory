package com.ifyou.axonory.ui.vault

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.EditorTextScale
import com.ifyou.axonory.files.ThemeMode
import com.ifyou.axonory.ui.common.Options

/** How the app looks. It has nothing to do with the open vault. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(appearance: AppearancePreferences, close: () -> Unit) = ModalBottomSheet(
    onDismissRequest = close,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Space.xl)) { AppearanceSection(appearance) }
}

@Composable
internal fun AppearanceSection(appearance: AppearancePreferences) {
    val settings by appearance.settings.collectAsStateWithLifecycle()
    val themes = listOf(
        ThemeMode.SYSTEM to R.string.appearance_theme_system,
        ThemeMode.LIGHT to R.string.appearance_theme_light,
        ThemeMode.DARK to R.string.appearance_theme_dark,
    )
    val scales = listOf(
        EditorTextScale.COMPACT to R.string.appearance_text_compact,
        EditorTextScale.DEFAULT to R.string.appearance_text_default,
        EditorTextScale.LARGE to R.string.appearance_text_large,
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(
            stringResource(R.string.appearance_heading),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(stringResource(R.string.appearance_theme_label), style = MaterialTheme.typography.labelLarge)
        Options(
            labels = themes.map { stringResource(it.second) },
            index = themes.indexOfFirst { it.first == settings.theme },
            enabled = true,
            color = MaterialTheme.colorScheme.surface,
            select = { appearance.setTheme(themes[it].first) },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = settings.dynamicColor,
                    role = Role.Switch,
                    onValueChange = appearance::setDynamicColor,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = Space.m)) {
                    Text(stringResource(R.string.appearance_dynamic_color), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.appearance_dynamic_color_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.dynamicColor,
                    onCheckedChange = null,
                )
            }
        }
        Text(stringResource(R.string.appearance_editor_text_label), style = MaterialTheme.typography.labelLarge)
        Options(
            labels = scales.map { stringResource(it.second) },
            index = scales.indexOfFirst { it.first == settings.editorScale },
            enabled = true,
            color = MaterialTheme.colorScheme.surface,
            select = { appearance.setEditorScale(scales[it].first) },
        )
    }
}
