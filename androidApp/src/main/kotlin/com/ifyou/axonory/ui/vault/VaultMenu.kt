package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.window.Area

/** The vaults of this device and what can be done with the open one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultMenu(editor: Editor, actions: VaultActions, close: () -> Unit) = ModalBottomSheet(
    onDismissRequest = close,
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    fun then(action: () -> Unit) = {
        close()
        action()
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.xl)) {
        editor.session.own?.let { working ->
            item(key = "/open", contentType = "section") {
                OpenVault(
                    working,
                    // A vault in a folder of the user is a copy already.
                    copy = then { actions.create(true) }.takeIf { working.location == null },
                    files = then { editor.navigator.turn(Area.FILES) },
                    trash = then(editor.navigator::openTrash),
                    export = then(actions.export),
                )
            }
        }
        item(key = "/heading", contentType = "heading") { Heading(stringResource(R.string.vault_heading_vaults)) }
        val open = editor.session.own?.identity
        known(editor.vaults.links, editor.vaults.names, open, { id -> if (id == open) close() else then { editor.vaults.open(id) }() }) {
            then { editor.vaults.askRemoval(it) }()
        }
        item(key = "/more", contentType = "section") {
            val demo = editor.session.storage is Demo
            MoreVaults(
                linked = editor.session.own?.location != null,
                demo = demo,
                create = then { actions.create(false) },
                openFolder = then(actions.open),
                openDemo = if (demo) close else then { editor.vaults.open(null) },
                sample = then(editor.vaults::openExample),
                import = then(actions.import),
            )
        }
    }
}

@Composable
private fun OpenVault(working: WorkingBrowser, copy: (() -> Unit)?, files: () -> Unit, trash: () -> Unit, export: () -> Unit) {
    Heading(working.label)
    var details by rememberSaveable(working.identity) { mutableStateOf(false) }
    TextButton({ details = true }) { Text(stringResource(R.string.vault_info)) }
    if (details) {
        val path = working.location?.displayPath(stringResource(R.string.internal_storage_prefix)) ?: working.privatePath.orEmpty()
        val hint = stringResource(if (working.location == null) R.string.vault_private_details else R.string.welcome_keeping)
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(working.label) },
            text = {
                Text(
                    stringResource(R.string.vault_details, path, hint, working.identity),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton({ details = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    Choice(R.drawable.folder, stringResource(R.string.area_files), stringResource(R.string.vault_files_desc), action = files)
    Choice(R.drawable.trash, stringResource(R.string.vault_trash), stringResource(R.string.vault_trash_desc), action = trash)
    if (copy != null) {
        Choice(R.drawable.up, stringResource(R.string.vault_save_copy), stringResource(R.string.vault_save_copy_desc), action = copy)
    }
    Choice(R.drawable.up, stringResource(R.string.vault_export), stringResource(R.string.vault_export_desc), action = export)
    HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun MoreVaults(
    linked: Boolean,
    demo: Boolean,
    create: () -> Unit,
    openFolder: () -> Unit,
    openDemo: () -> Unit,
    sample: () -> Unit,
    import: () -> Unit,
) {
    HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
    Choice(R.drawable.plus, stringResource(R.string.welcome_create_new), stringResource(R.string.vault_create_new_desc), action = create)
    Choice(
        R.drawable.folder,
        stringResource(R.string.welcome_open_existing),
        stringResource(R.string.vault_open_existing_desc),
        action = openFolder,
    )
    if (linked) Notice(stringResource(R.string.welcome_keeping))
    HorizontalDivider(Modifier.padding(vertical = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
    Heading(stringResource(R.string.vault_heading_testing))
    Choice(R.drawable.file, stringResource(R.string.vault_demo), stringResource(R.string.vault_demo_desc), demo, action = openDemo)
    Choice(R.drawable.projects, stringResource(R.string.welcome_create_sample), stringResource(R.string.vault_sample_desc), action = sample)
    Choice(R.drawable.down, stringResource(R.string.welcome_import_copy), stringResource(R.string.vault_import_desc), action = import)
}

/** Vaults of this device, wherever they lie. */
private fun LazyListScope.known(
    links: Map<String, FolderLink>,
    names: Map<String, String>,
    open: String?,
    choose: (String) -> Unit,
    remove: (String) -> Unit,
) {
    items(links.entries.toList(), key = { "folder ${it.key}" }, contentType = { "vault" }) { (id, link) ->
        Choice(R.drawable.folder, link.name, link.displayPath(stringResource(R.string.internal_storage_prefix)), open == id, {
            remove(id)
        }, true) { choose(id) }
    }
    items(names.keys.toList(), key = { it }, contentType = { "vault" }) { id ->
        Choice(
            R.drawable.layers,
            names.getValue(id),
            stringResource(R.string.vault_private_location),
            open == id,
            { remove(id) },
            false,
        ) { choose(id) }
    }
}

@Composable
private fun Choice(
    icon: Int,
    title: String,
    description: String,
    active: Boolean = false,
    remove: (() -> Unit)? = null,
    linked: Boolean = false,
    action: () -> Unit,
) {
    ListItem(
        onClick = action,
        supportingContent = { Text(description) },
        leadingContent = {
            AppIcon(icon, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary)
                if (remove != null) RemoveVault(title, linked, remove)
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = Modifier.semantics { selected = active },
    ) { Text(title) }
}

/** A vault in a folder is disconnected, a private one deleted. The question follows. */
@Composable
internal fun RemoveVault(title: String, linked: Boolean, action: () -> Unit) {
    val verb = stringResource(if (linked) R.string.action_disconnect else R.string.action_delete)
    IconButton(action) {
        Icon(painterResource(if (linked) R.drawable.close else R.drawable.trash), stringResource(R.string.vault_remove_cd, verb, title))
    }
}
