package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.designsystem.*
import com.ifyou.axonory.ui.common.*

@Composable
internal fun VaultLossDialog(vaults: VaultController, loss: VaultLoss, copy: () -> Unit) {
    val private = loss.link == null
    val close = { vaults.loss = null }
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(if (private) R.string.vault_loss_delete_title else R.string.vault_loss_disconnect_title, loss.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.m)) {
                Text(loss.text)
                if (private && loss.contents != null) {
                    if (loss.open) TextButton({
                        close()
                        copy()
                    }) { Text(stringResource(R.string.vault_loss_save_copy_first)) }
                    else Text(stringResource(R.string.vault_loss_open_first_hint))
                }
            }
        },
        confirmButton = { TextButton(vaults::remove, enabled = !vaults.busy,
            colors = if (private) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()) {
            Text(stringResource(if (private) R.string.action_delete_permanently else R.string.action_disconnect))
        } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.action_cancel)) } })
}
