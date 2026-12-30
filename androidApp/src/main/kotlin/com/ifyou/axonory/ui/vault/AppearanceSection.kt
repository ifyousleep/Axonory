package com.ifyou.axonory.ui.vault

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.overlay
import com.ifyou.axonory.files.AppearancePreferences
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.EditorTextScale
import com.ifyou.axonory.files.ThemeMode
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.Caption
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.Sheet
import com.ifyou.axonory.ui.common.inset

/** Vault tools, appearance preferences, and extra options. */
@Composable
internal fun SettingsSheet(editor: Editor, actions: VaultActions, appearance: AppearancePreferences?, close: () -> Unit) {
    fun then(action: () -> Unit) = {
        close()
        action()
    }
    val working = editor.session.own
    val demo = editor.session.storage is Demo
    val vaultTools = working?.let { current ->
        listOfNotNull(
            Choice(
                R.drawable.trash,
                stringResource(R.string.vault_trash),
                stringResource(R.string.vault_trash_desc),
                then(editor.navigator::openTrash),
            ),
            // A vault in a folder of the user is a copy already.
            Choice(
                R.drawable.up,
                stringResource(R.string.vault_save_copy),
                stringResource(R.string.vault_save_copy_desc),
                then { actions.create(true) },
            ).takeIf { current.location == null },
            Choice(
                R.drawable.up,
                stringResource(R.string.vault_export),
                stringResource(R.string.vault_export_desc),
                then(actions.export),
            ),
            Choice(R.drawable.up, stringResource(R.string.backup_create), "AXB1 · ZIP", then { editor.vaults.configure(true) }),
        )
    }.orEmpty()
    val restore = listOf(
        Choice(
            R.drawable.down,
            stringResource(R.string.backup_restore),
            stringResource(R.string.backup_destination),
            then {
                editor.vaults.configure(false)
            },
        ),
    )
    val extras = listOf(
        Choice(
            R.drawable.file,
            stringResource(R.string.vault_demo),
            stringResource(R.string.vault_demo_desc),
            if (demo) close else then { editor.vaults.open(null) },
            demo,
        ),
        Choice(
            R.drawable.projects,
            stringResource(R.string.welcome_create_sample),
            stringResource(R.string.vault_sample_desc),
            then(editor.vaults::openExample),
        ),
        Choice(
            R.drawable.down,
            stringResource(R.string.welcome_import_copy),
            stringResource(R.string.vault_import_desc),
            then(actions.import),
        ),
    )
    Sheet(stringResource(R.string.settings_title), close) {
        if (working != null) {
            item(key = "/vault", contentType = "heading") { Heading(working.label) }
            choices("tools", vaultTools)
        }
        choices("restore", restore)
        if (appearance != null) {
            item(key = "/appearance-heading", contentType = "heading") { Heading(stringResource(R.string.appearance_heading)) }
            item(key = "/appearance", contentType = "section") { AppearanceSection(appearance) }
        }
        item(key = "/tests", contentType = "heading") { Heading(stringResource(R.string.vault_heading_testing)) }
        choices("tests", extras)
    }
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
    val card = MaterialTheme.overlay.card
    Column(inset.padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Caption(stringResource(R.string.appearance_theme_label))
        Options(
            labels = themes.map { stringResource(it.second) },
            index = themes.indexOfFirst { it.first == settings.theme },
            enabled = true,
            color = card,
            select = { appearance.setTheme(themes[it].first) },
        )
        Caption(stringResource(R.string.appearance_editor_text_label), Modifier.padding(top = Space.m))
        Options(
            labels = scales.map { stringResource(it.second) },
            index = scales.indexOfFirst { it.first == settings.editorScale },
            enabled = true,
            color = card,
            select = { appearance.setEditorScale(scales[it].first) },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlockRow(
                0,
                1,
                Modifier.padding(top = Space.l).clip(MaterialTheme.shapes.large)
                    .toggleable(settings.dynamicColor, role = Role.Switch, onValueChange = appearance::setDynamicColor),
                color = card,
            ) {
                RowText(stringResource(R.string.appearance_dynamic_color), stringResource(R.string.appearance_dynamic_color_desc))
                Switch(settings.dynamicColor, onCheckedChange = null)
            }
        }
    }
}
