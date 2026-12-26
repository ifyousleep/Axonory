package com.ifyou.axonory.ui.vault

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.EditorTextScale
import com.ifyou.axonory.files.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceSection(appearance: AppearancePreferences) {
    val settings by appearance.settings.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(
            stringResource(R.string.appearance_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.appearance_theme_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val themes = listOf(
                ThemeMode.SYSTEM to R.string.appearance_theme_system,
                ThemeMode.LIGHT to R.string.appearance_theme_light,
                ThemeMode.DARK to R.string.appearance_theme_dark,
            )
            themes.forEachIndexed { index, (mode, labelRes) ->
                SegmentedButton(
                    selected = settings.theme == mode,
                    onClick = { appearance.setTheme(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = themes.size),
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Row(
                Modifier.fillMaxWidth(),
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
                    onCheckedChange = appearance::setDynamicColor,
                )
            }
        }
        Text(stringResource(R.string.appearance_editor_text_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val scales = listOf(
                EditorTextScale.COMPACT to R.string.appearance_text_compact,
                EditorTextScale.DEFAULT to R.string.appearance_text_default,
                EditorTextScale.LARGE to R.string.appearance_text_large,
            )
            scales.forEachIndexed { index, (scale, labelRes) ->
                SegmentedButton(
                    selected = settings.editorScale == scale,
                    onClick = { appearance.setEditorScale(scale) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = scales.size),
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}
