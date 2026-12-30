package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.common.Sheet
import com.ifyou.axonory.ui.common.SheetRow
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.window.Area

/** The vaults of this device and what can be done with the open one. */
@Composable
internal fun VaultMenu(editor: Editor, actions: VaultActions, close: () -> Unit) {
    fun then(action: () -> Unit) = {
        close()
        action()
    }
    val working = editor.session.own
    val demo = editor.session.storage is Demo
    var details by rememberSaveable(working?.identity) { mutableStateOf(false) }
    val open = working?.identity
    val prefix = stringResource(R.string.internal_storage_prefix)
    val private = stringResource(R.string.vault_private_location)
    val vaults = editor.vaults.links.map { (id, link) -> Vault(id, link.name, link.displayPath(prefix), linked = true) } +
        editor.vaults.names.map { (id, name) -> Vault(id, name, private, linked = false) }
    val own = working?.let {
        openChoices(
            it,
            files = then { editor.navigator.turn(Area.FILES) },
            trash = then(editor.navigator::openTrash),
            copy = then { actions.create(true) },
            export = then(actions.export),
            details = { details = true },
        )
    }.orEmpty()
    val more = listOf(
        Choice(
            R.drawable.plus,
            stringResource(R.string.welcome_create_new),
            stringResource(R.string.vault_create_new_desc),
            then { actions.create(false) },
        ),
        Choice(
            R.drawable.folder,
            stringResource(R.string.welcome_open_existing),
            stringResource(R.string.vault_open_existing_desc),
            then(actions.open),
        ),
    )
    val tests = listOf(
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
    Sheet(working?.label ?: stringResource(R.string.vault_heading_vaults), close) {
        choices("own", own)
        if (own.isNotEmpty() && vaults.isNotEmpty()) {
            item(key = "/vaults", contentType = "heading") { Heading(stringResource(R.string.vault_heading_vaults)) }
        }
        itemsIndexed(vaults, key = { _, vault ->
            (if (vault.linked) "folder " else "private ") + vault.id
        }, contentType = { _, _ -> "vault" }) { index, vault ->
            val active = vault.id == open
            SheetRow(
                index,
                vaults.size,
                vault.name,
                if (active) close else then { editor.vaults.open(vault.id) },
                vault.place,
                active,
                { VaultSign(if (vault.linked) R.drawable.folder else R.drawable.layers, active) },
            ) { RemoveVault(vault.name, vault.linked, then { editor.vaults.askRemoval(vault.id) }) }
        }
        item(key = "/gap", contentType = "gap") { Spacer(Modifier.height(Space.s)) }
        choices("more", more)
        if (working?.location != null) item(key = "/keeping", contentType = "hint") { Notice(stringResource(R.string.welcome_keeping)) }
        item(key = "/tests", contentType = "heading") { Heading(stringResource(R.string.vault_heading_testing)) }
        choices("tests", tests)
    }
    // Over the sheet, to which it leads back.
    if (details && working != null) VaultDetails(working) { details = false }
}

/** A vault of this device: in a folder of the user, or inside the app. */
private class Vault(val id: String, val name: String, val place: String, val linked: Boolean)

/** One row of the menu that does something. */
private class Choice(val icon: Int, val title: String, val caption: String, val run: () -> Unit, val chosen: Boolean? = null)

private fun LazyListScope.choices(block: String, choices: List<Choice>) =
    itemsIndexed(choices, key = { index, _ -> "/$block/$index" }, contentType = { _, _ -> "choice" }) { index, choice ->
        SheetRow(
            index,
            choices.size,
            choice.title,
            choice.run,
            choice.caption,
            choice.chosen,
            sign = { VaultSign(choice.icon, choice.chosen == true) },
        )
    }

@Composable
private fun VaultSign(icon: Int, active: Boolean) =
    AppIcon(icon, tint = with(MaterialTheme.colorScheme) { if (active) primary else onSurfaceVariant })

/** What can be done with the open vault. */
@Composable
private fun openChoices(
    working: WorkingBrowser,
    files: () -> Unit,
    trash: () -> Unit,
    copy: () -> Unit,
    export: () -> Unit,
    details: () -> Unit,
) = listOfNotNull(
    Choice(R.drawable.folder, stringResource(R.string.area_files), stringResource(R.string.vault_files_desc), files),
    Choice(R.drawable.trash, stringResource(R.string.vault_trash), stringResource(R.string.vault_trash_desc), trash),
    // A vault in a folder of the user is a copy already.
    Choice(R.drawable.up, stringResource(R.string.vault_save_copy), stringResource(R.string.vault_save_copy_desc), copy)
        .takeIf { working.location == null },
    Choice(R.drawable.up, stringResource(R.string.vault_export), stringResource(R.string.vault_export_desc), export),
    Choice(R.drawable.layers, stringResource(R.string.vault_info), stringResource(R.string.vault_info_desc), details),
)

@Composable
private fun VaultDetails(working: WorkingBrowser, close: () -> Unit) {
    val path = working.location?.displayPath(stringResource(R.string.internal_storage_prefix)) ?: working.privatePath.orEmpty()
    val hint = stringResource(if (working.location == null) R.string.vault_private_details else R.string.welcome_keeping)
    Question(working.label, stringResource(R.string.action_close), close, null, close) {
        Text(stringResource(R.string.vault_details, path, hint, working.identity), Modifier.verticalScroll(rememberScrollState()))
    }
}

/** A vault in a folder is disconnected, a private one deleted. The question follows. */
@Composable
internal fun RemoveVault(title: String, linked: Boolean, action: () -> Unit) {
    val verb = stringResource(if (linked) R.string.action_disconnect else R.string.action_delete)
    BarButton(
        if (linked) R.drawable.close else R.drawable.trash,
        stringResource(R.string.vault_remove_cd, verb, title),
        enabled = true,
        onClick = action,
    )
}
