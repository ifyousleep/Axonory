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
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.Notice
import com.ifyou.axonory.ui.common.Question
import com.ifyou.axonory.ui.common.Sheet
import com.ifyou.axonory.ui.common.SheetRow

/** The vaults of this device: switching, creating, opening, and reading details about the active one. */
@Composable
internal fun VaultMenu(editor: Editor, actions: VaultActions, close: () -> Unit) {
    fun then(action: () -> Unit) = {
        close()
        action()
    }
    val working = editor.session.own
    var details by rememberSaveable(working?.identity) { mutableStateOf(false) }
    val open = working?.identity
    val prefix = stringResource(R.string.internal_storage_prefix)
    val private = stringResource(R.string.vault_private_location)
    val vaults = editor.vaults.links.map { (id, link) -> Vault(id, link.name, link.displayPath(prefix), linked = true) } +
        editor.vaults.names.map { (id, name) -> Vault(id, name, private, linked = false) }
    val more = listOfNotNull(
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
        Choice(
            R.drawable.layers,
            stringResource(R.string.vault_info),
            stringResource(R.string.vault_info_desc),
            { details = true },
        ).takeIf { working != null },
    )
    Sheet(stringResource(R.string.vault_heading_vaults), close) {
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
        if (vaults.isNotEmpty()) item(key = "/gap", contentType = "gap") { Spacer(Modifier.height(Space.s)) }
        choices("more", more)
        if (working?.location != null) item(key = "/keeping", contentType = "hint") { Notice(stringResource(R.string.welcome_keeping)) }
    }
    // Over the sheet, to which it leads back.
    if (details && working != null) VaultDetails(working) { details = false }
}

/** A vault of this device: in a folder of the user, or inside the app. */
private class Vault(val id: String, val name: String, val place: String, val linked: Boolean)

/** One row of a menu sheet that does something. */
internal class Choice(val icon: Int, val title: String, val caption: String, val run: () -> Unit, val chosen: Boolean? = null)

internal fun LazyListScope.choices(block: String, choices: List<Choice>) =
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
internal fun VaultSign(icon: Int, active: Boolean) =
    AppIcon(icon, tint = with(MaterialTheme.colorScheme) { if (active) primary else onSurfaceVariant })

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
