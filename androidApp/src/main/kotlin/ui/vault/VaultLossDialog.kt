package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.ui.Editor

@Composable
internal fun VaultLossDialog(editor: Editor, loss: VaultLoss, copy: () -> Unit) {
    val private = loss.link == null
    val close = { editor.vaults.loss = null }
    AlertDialog(onDismissRequest = close,
        title = { Text(if (private) "Удалить «${loss.name}» навсегда?" else "Отключить «${loss.name}»?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(loss.text)
                if (private && loss.contents != null) {
                    if (loss.open) TextButton({
                        close()
                        copy()
                    }) { Text("Сначала сохранить копию в папке") }
                    else Text("Чтобы сохранить копию в папке, сначала откройте это хранилище.")
                }
            }
        },
        confirmButton = { TextButton(editor.vaults::remove, enabled = !editor.busy,
            colors = if (private) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()) { Text(if (private) "Удалить навсегда" else "Отключить") } },
        dismissButton = { TextButton(close) { Text("Отмена") } })
}
