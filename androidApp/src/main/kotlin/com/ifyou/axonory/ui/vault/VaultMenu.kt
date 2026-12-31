package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BarButton
import com.ifyou.axonory.ui.common.Sheet
import com.ifyou.axonory.ui.common.SheetRow

/** The vaults of this device: another one is opened, created or found. What changes or removes a vault has a page of its own. */
@Composable
internal fun VaultMenu(editor: Editor, actions: VaultActions, close: () -> Unit) {
    val open = editor.session.own?.identity
    val vaults = knownVaults(editor.vaults)
    val more = listOf(
        Choice(
            R.drawable.plus,
            stringResource(R.string.welcome_create_new),
            stringResource(R.string.vault_create_new_desc),
            { actions.create(false) },
        ),
        Choice(
            R.drawable.folder,
            stringResource(R.string.welcome_open_existing),
            stringResource(R.string.vault_open_existing_desc),
            actions.open,
        ),
    )
    Sheet(stringResource(R.string.vault_heading_vaults), close) {
        itemsIndexed(vaults, key = { _, vault -> vault.key }, contentType = { _, _ -> "vault" }) { index, vault ->
            val active = vault.id == open
            SheetRow(
                index,
                vaults.size,
                vault.name,
                if (active) ({}) else ({ editor.vaults.open(vault.id) }),
                vault.place,
                active,
            ) { VaultSign(vault.icon, active) }
        }
        if (vaults.isNotEmpty()) item(key = "/gap", contentType = "gap") { Spacer(Modifier.height(Space.s)) }
        itemsIndexed(more, key = { index, _ -> "/more/$index" }, contentType = { _, _ -> "choice" }) { index, choice ->
            SheetRow(index, more.size, choice.title, choice.run, choice.caption) { VaultSign(choice.icon, active = false) }
        }
    }
}

/** A vault of this device: in a folder of the user, or inside the app. */
internal class KnownVault(val id: String, val name: String, val place: String, val linked: Boolean) {
    val key get() = (if (linked) "folder " else "private ") + id
    val icon get() = if (linked) R.drawable.folder else R.drawable.layers
}

@Composable
internal fun knownVaults(vaults: VaultController): List<KnownVault> {
    val prefix = stringResource(R.string.internal_storage_prefix)
    val private = stringResource(R.string.vault_private_location)
    return vaults.links.map { (id, link) -> KnownVault(id, link.name, link.displayPath(prefix), linked = true) } +
        vaults.names.map { (id, name) -> KnownVault(id, name, private, linked = false) }
}

/** One row that does something or leads to a page. */
internal class Choice(
    val icon: Int,
    val title: String,
    val caption: String,
    val run: () -> Unit,
    val chosen: Boolean = false,
    val dialog: Boolean = false,
    val danger: Boolean = false,
)

@Composable
private fun VaultSign(icon: Int, active: Boolean) =
    AppIcon(icon, tint = with(MaterialTheme.colorScheme) { if (active) primary else onSurfaceVariant })

/** A vault in a folder is disconnected, a private one deleted. The question follows. */
@Composable
internal fun RemoveVault(title: String, linked: Boolean, enabled: Boolean = true, action: () -> Unit) {
    val verb = stringResource(if (linked) R.string.action_disconnect else R.string.action_delete)
    val tint = with(MaterialTheme.colorScheme) { if (linked) onSurfaceVariant else error }
    BarButton(
        if (linked) R.drawable.close else R.drawable.trash,
        stringResource(R.string.vault_remove_cd, verb, title),
        enabled = enabled,
        tint = tint,
        onClick = action,
    )
}
